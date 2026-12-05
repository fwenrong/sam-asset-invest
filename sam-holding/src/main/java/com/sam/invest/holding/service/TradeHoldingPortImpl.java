package com.sam.invest.holding.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.sam.invest.holding.dal.dataobject.HoldingDO;
import com.sam.invest.holding.dal.mysql.HoldingLotMapper;
import com.sam.invest.holding.dal.mysql.HoldingMapper;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.trade.enums.ErrorCodeConstants;
import com.sam.invest.trade.service.port.TradeHoldingPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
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
    @Transactional(rollbackFor = Exception.class)
    public void freezeForRedeem(Long customerId, Long productId,
                                BigDecimal freezeShares, BigDecimal minRedeemShares, BigDecimal minHoldingShares) {
        if (freezeShares == null || freezeShares.compareTo(BigDecimal.ZERO) <= 0) {
            throw ErrorCodeConstants.ORDER_AMOUNT_INVALID.exception();
        }
        HoldingDO locked = holdingMapper.lockByCustomerProduct(customerId, productId);
        if (locked == null) {
            throw ErrorCodeConstants.HOLDING_AVAILABLE_INSUFFICIENT.exception(
                    "客户当前未持有该产品份额，无法赎回");
        }
        BigDecimal total = nonNull(locked.getShares());
        BigDecimal frozen = nonNull(locked.getFrozenShares());
        BigDecimal available = total.subtract(frozen).max(BigDecimal.ZERO);

        if (available.compareTo(freezeShares) < 0) {
            throw ErrorCodeConstants.HOLDING_AVAILABLE_INSUFFICIENT.exception(
                    "可用持仓份额不足：当前可用 " + available.setScale(2, RoundingMode.HALF_UP)
                            + " 份（总 " + total.setScale(2, RoundingMode.HALF_UP)
                            + " / 在途冻结 " + frozen.setScale(2, RoundingMode.HALF_UP)
                            + "），本次申请需 " + freezeShares.setScale(2, RoundingMode.HALF_UP) + " 份");
        }

        BigDecimal minRedeem = minRedeemShares == null ? BigDecimal.ZERO : minRedeemShares;
        BigDecimal minKeep = minHoldingShares == null ? BigDecimal.ZERO : minHoldingShares;
        BigDecimal remaining = available.subtract(freezeShares);
        // 最低赎回份额校验（允许全部清仓时豁免，部分赎回须 >= 最低赎回份额）
        if (remaining.compareTo(BigDecimal.ZERO) > 0 && freezeShares.compareTo(minRedeem) < 0) {
            throw ErrorCodeConstants.ORDER_BELOW_MIN_REDEEM.exception(
                    "低于最低赎回份额（" + minRedeem.setScale(2, RoundingMode.HALF_UP)
                            + " 份），部分赎回请提高金额或选择全部赎回");
        }
        // 最低保留份额校验（清零允许；若留有余额且 0 < remaining < minKeep 则拦截）
        if (remaining.compareTo(BigDecimal.ZERO) > 0 && remaining.compareTo(minKeep) < 0) {
            throw ErrorCodeConstants.ORDER_BELOW_MIN_REMAINING.exception(
                    "赎回后剩余可用份额 " + remaining.setScale(2, RoundingMode.HALF_UP)
                            + " 份低于产品最低保留份额 " + minKeep.setScale(2, RoundingMode.HALF_UP)
                            + " 份，请减少金额或全额赎回");
        }

        BigDecimal newFrozen = frozen.add(freezeShares);
        holdingMapper.update(null, new LambdaUpdateWrapper<HoldingDO>()
                .eq(HoldingDO::getId, locked.getId())
                .set(HoldingDO::getFrozenShares, newFrozen)
                .set(HoldingDO::getUpdater, getUsernameOrSystem()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public BigDecimal freezeFullAvailableForRedeem(Long customerId, Long productId) {
        HoldingDO locked = holdingMapper.lockByCustomerProduct(customerId, productId);
        if (locked == null) {
            throw ErrorCodeConstants.HOLDING_AVAILABLE_INSUFFICIENT.exception("客户当前未持有该产品份额，无法清仓");
        }
        BigDecimal total = nonNull(locked.getShares());
        BigDecimal frozen = nonNull(locked.getFrozenShares());
        BigDecimal available = total.subtract(frozen).max(BigDecimal.ZERO);
        if (available.compareTo(BigDecimal.ZERO) <= 0) {
            throw ErrorCodeConstants.HOLDING_AVAILABLE_INSUFFICIENT.exception(
                    "可用持仓份额为 0（总 " + total.setScale(2, RoundingMode.HALF_UP)
                            + " / 在途冻结 " + frozen.setScale(2, RoundingMode.HALF_UP) + "）");
        }
        BigDecimal newFrozen = frozen.add(available);
        holdingMapper.update(null, new LambdaUpdateWrapper<HoldingDO>()
                .eq(HoldingDO::getId, locked.getId())
                .set(HoldingDO::getFrozenShares, newFrozen)
                .set(HoldingDO::getUpdater, getUsernameOrSystem()));
        return available;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void unfreezeForRedeem(Long customerId, Long productId, BigDecimal unfreezeShares) {
        if (unfreezeShares == null || unfreezeShares.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        HoldingDO locked = holdingMapper.lockByCustomerProduct(customerId, productId);
        if (locked == null) {
            return;
        }
        BigDecimal frozen = nonNull(locked.getFrozenShares());
        BigDecimal release = frozen.min(unfreezeShares);
        BigDecimal newFrozen = frozen.subtract(release).max(BigDecimal.ZERO);
        holdingMapper.update(null, new LambdaUpdateWrapper<HoldingDO>()
                .eq(HoldingDO::getId, locked.getId())
                .set(HoldingDO::getFrozenShares, newFrozen)
                .set(HoldingDO::getUpdater, getUsernameOrSystem()));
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
