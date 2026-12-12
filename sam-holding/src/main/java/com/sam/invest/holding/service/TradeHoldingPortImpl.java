package com.sam.invest.holding.service;

import com.sam.invest.holding.dal.dataobject.HoldingDO;
import com.sam.invest.holding.dal.mysql.HoldingLotMapper;
import com.sam.invest.holding.dal.mysql.HoldingMapper;
import com.sam.invest.holding.service.manager.HoldingManager;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.trade.enums.ErrorCodeConstants;
import com.sam.invest.trade.service.port.TradeHoldingPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;

import static com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem;

/**
 * 持仓域对交易域 {@link TradeHoldingPort} 的适配器实现。
 *
 * <p>锁序约束：所有对持仓的并发冻结/解冻均通过 {@code SELECT ... FOR UPDATE} 串行于持仓行上，
 * 与 TA 确认路径保持一致的加锁方向，避免死锁环。
 */
@Service
@RequiredArgsConstructor
public class TradeHoldingPortImpl implements TradeHoldingPort {

    private final HoldingMapper holdingMapper;
    private final HoldingLotMapper lotMapper;
    private final HoldingService holdingService;
    private final HoldingManager holdingManager;

    @Override
    public HoldingSnapshot getSnapshot(Long customerId, Long productId) {
        HoldingDO holding = holdingMapper.selectByCustomerAndProduct(customerId, productId);
        boolean everHeld = holding != null || lotMapper.countHistoryLots(customerId, productId) > 0;
        if (holding == null) {
            return new HoldingSnapshot(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, everHeld);
        }
        BigDecimal total = nonNull(holding.getShares());
        BigDecimal frozen = nonNull(holding.getFrozenShares());
        BigDecimal available = total.subtract(frozen).max(BigDecimal.ZERO);
        return new HoldingSnapshot(total, frozen, available, everHeld);
    }

    @Override
    public void freezeForRedeem(Long customerId, Long productId,
                                BigDecimal freezeShares, BigDecimal minRedeemShares, BigDecimal minHoldingShares) {
        if (freezeShares == null || freezeShares.compareTo(BigDecimal.ZERO) <= 0) {
            throw ErrorCodeConstants.ORDER_AMOUNT_INVALID.exception();
        }
        holdingManager.freezeForRedeemAtomically(
                customerId, productId, freezeShares, minRedeemShares, minHoldingShares, getUsernameOrSystem());
    }

    @Override
    public BigDecimal freezeFullAvailableForRedeem(Long customerId, Long productId) {
        return holdingManager.freezeFullAvailableForRedeemAtomically(customerId, productId, getUsernameOrSystem());
    }

    @Override
    public void unfreezeForRedeem(Long customerId, Long productId, BigDecimal unfreezeShares) {
        if (unfreezeShares == null || unfreezeShares.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        holdingManager.unfreezeForRedeemAtomically(customerId, productId, unfreezeShares, getUsernameOrSystem());
    }

    @Override
    public RedeemFeeEstimate estimateRedeemFee(ProductDO product, Long customerId,
                                               Long amountFen, BigDecimal redeemShares, LocalDate refDate) {
        return holdingService.calcOrConsumeRedeemLots(product, customerId, amountFen, redeemShares, refDate, false);
    }

    @Override
    public BigDecimal getProductTotalShares(Long productId) {
        BigDecimal total = holdingMapper.sumTotalSharesByProduct(productId);
        return total == null ? BigDecimal.ZERO : total;
    }

    private static BigDecimal nonNull(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
