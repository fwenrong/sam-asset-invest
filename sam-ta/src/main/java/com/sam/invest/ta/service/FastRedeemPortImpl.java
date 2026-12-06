package com.sam.invest.ta.service;

import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.customer.service.CustomerFundAccountService;
import com.sam.invest.holding.dal.dataobject.HoldingDO;
import com.sam.invest.holding.service.HoldingService;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.ta.dal.dataobject.ShareLedgerEntryDO;
import com.sam.invest.ta.dal.dataobject.TaConfirmDO;
import com.sam.invest.ta.dal.mysql.ShareLedgerEntryMapper;
import com.sam.invest.ta.dal.mysql.TaConfirmMapper;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.service.port.TradeFastRedeemPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;

/**
 * 货币基金 T+0 快速赎回实时确认与垫资端口实现（与下单同事务提交，确保份额扣减、台账与资金到账原子一致）。
 */
@Service
@RequiredArgsConstructor
public class FastRedeemPortImpl implements TradeFastRedeemPort {

    private static final int BIZ_TYPE_FAST_REDEEM = 7;

    private final ProductService productService;
    private final HoldingService holdingService;
    private final ShareLedgerEntryMapper ledgerMapper;
    private final TaConfirmMapper confirmMapper;
    private final CustomerFundAccountService fundAccountService;
    private final SerialService serialService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public FastRedeemOutcome executeFastRedeem(TradeOrderDO order, ProductDO product, Long fundAccountId,
                                                BigDecimal shares, LocalDate applyDate, String operator) {
        if (shares == null || shares.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ServiceException(400, "快赎份额必须大于 0");
        }
        BigDecimal nav = product.getNav() != null && product.getNav().compareTo(BigDecimal.ZERO) > 0
                ? product.getNav() : BigDecimal.ONE;
        long amountFen = MoneyUtil.toFen(shares.multiply(nav));

        // 1. 原子扣减产品 T+0 垫资池额度（并发超额直接回滚拒绝）
        productService.consumeQuickRedeemPool(product.getId(), amountFen);

        // 2. 行锁校验持仓可用份额，消费 FIFO 批次，写份额台账并立即扣减持仓
        HoldingDO locked = holdingService.lockOrCreateHolding(order.getCustomerId(), product.getId());
        BigDecimal frozen = locked.getFrozenShares() == null ? BigDecimal.ZERO : locked.getFrozenShares();
        BigDecimal available = locked.getShares().subtract(frozen).max(BigDecimal.ZERO);
        if (available.compareTo(shares) < 0) {
            throw new ServiceException(400, "可用份额不足，无法完成 T+0 快速赎回");
        }
        holdingService.calcOrConsumeRedeemLots(product, order.getCustomerId(), amountFen, shares, applyDate, true);

        long costDeduct = calcProportionalCost(locked, shares);
        BigDecimal afterShares = locked.getShares().subtract(shares);
        String key = serialService.dateKey("TA");
        String confirmNo = key + serialService.nextFormatted(key, 8);

        ShareLedgerEntryDO ledger = new ShareLedgerEntryDO();
        ledger.setCustomerId(order.getCustomerId());
        ledger.setProductId(product.getId());
        ledger.setProductCode(product.getProductCode());
        ledger.setBizType(BIZ_TYPE_FAST_REDEEM);
        ledger.setConfirmNo(confirmNo);
        ledger.setBizDate(applyDate);
        ledger.setChangeShares(shares.negate());
        ledger.setNav(nav);
        ledger.setAmount(amountFen);
        ledger.setAfterShares(afterShares);
        ledgerMapper.insert(ledger);

        holdingService.applyDelta(locked, shares.negate(), -costDeduct);

        TaConfirmDO confirm = new TaConfirmDO();
        confirm.setConfirmNo(confirmNo);
        confirm.setOrderId(order.getId());
        confirm.setOrderNo(order.getOrderNo());
        confirm.setBizType(BIZ_TYPE_FAST_REDEEM);
        confirm.setCustomerId(order.getCustomerId());
        confirm.setCustomerName(order.getCustomerName());
        confirm.setProductId(product.getId());
        confirm.setProductCode(product.getProductCode());
        confirm.setProductName(product.getName());
        confirm.setApplyDate(applyDate);
        confirm.setConfirmDate(applyDate);
        confirm.setNav(nav);
        confirm.setConfirmShares(shares);
        confirm.setConfirmAmount(amountFen);
        confirm.setFee(0L);
        confirm.setAppliedFeeRate(BigDecimal.ZERO);
        confirm.setFeeRemark("货币基金T+0快速赎回零费用实时到账");
        confirm.setStatus(0);
        confirmMapper.insert(confirm);

        // 3. 垫资实时入账客户资金账户
        fundAccountService.creditInflow(order.getCustomerId(), fundAccountId, "FAST_REDEEM_INFLOW",
                amountFen, order.getOrderNo(), confirmNo, "货币基金T+0快速赎回实时到账");

        return new FastRedeemOutcome(confirmNo, nav, shares, amountFen);
    }

    private long calcProportionalCost(HoldingDO locked, BigDecimal shares) {
        long currentCost = locked.getCostAmount() == null ? 0L : Math.max(0L, locked.getCostAmount());
        if (currentCost == 0L || locked.getShares().compareTo(BigDecimal.ZERO) <= 0) {
            return 0L;
        }
        if (locked.getShares().compareTo(shares) <= 0) {
            return currentCost;
        }
        long prop = BigDecimal.valueOf(currentCost).multiply(shares)
                .divide(locked.getShares(), 0, RoundingMode.HALF_UP).longValue();
        return Math.max(0L, Math.min(currentCost, prop));
    }
}
