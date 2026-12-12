package com.sam.invest.holding.service.manager;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.holding.dal.dataobject.HoldingDO;
import com.sam.invest.holding.dal.dataobject.HoldingLotDO;
import com.sam.invest.holding.dal.dataobject.HoldingSnapshotDO;
import com.sam.invest.holding.dal.mysql.HoldingLotMapper;
import com.sam.invest.holding.dal.mysql.HoldingMapper;
import com.sam.invest.holding.dal.mysql.HoldingSnapshotMapper;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.dal.mysql.ProductMapper;
import com.sam.invest.product.service.FeeRateMatch;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.trade.enums.ErrorCodeConstants;
import com.sam.invest.trade.service.FeeCalculator;
import com.sam.invest.trade.service.port.TradeHoldingPort;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 持仓与份额批次原子事务 Manager：承载 {@code SELECT ... FOR UPDATE} 行锁、批次 FIFO 扣减、冻结及快照分块写入。
 */
@Component
@RequiredArgsConstructor
public class HoldingManager {

    private final HoldingMapper holdingMapper;
    private final HoldingLotMapper lotMapper;
    private final HoldingSnapshotMapper snapshotMapper;
    private final ProductMapper productMapper;
    private final ProductService productService;
    private final FeeCalculator feeCalculator;

    @Transactional(rollbackFor = Exception.class)
    public HoldingDO lockOrCreateHoldingAtomically(Long customerId, Long productId, String operator) {
        return lockOrCreateInternal(customerId, productId, operator);
    }

    private HoldingDO lockOrCreateInternal(Long customerId, Long productId, String operator) {
        HoldingDO holding = holdingMapper.lockByCustomerProduct(customerId, productId);
        if (holding != null) {
            return holding;
        }
        ProductDO product = productMapper.selectById(productId);
        HoldingDO fresh = new HoldingDO();
        fresh.setCustomerId(customerId);
        fresh.setProductId(productId);
        fresh.setProductCode(product.getProductCode());
        fresh.setProductName(product.getName());
        fresh.setShares(BigDecimal.ZERO);
        fresh.setFrozenShares(BigDecimal.ZERO);
        fresh.setCostAmount(0L);
        fresh.setDividendMethod(0);
        fresh.setCreator(operator);
        fresh.setUpdater(operator);
        fresh.setCreateTime(LocalDateTime.now());
        try {
            holdingMapper.insert(fresh);
        } catch (DuplicateKeyException ex) {
            // 并发首建：另一事务已插入，走行锁读取
        }
        return holdingMapper.lockByCustomerProduct(customerId, productId);
    }

    @Transactional(rollbackFor = Exception.class)
    public void addLotAtomically(HoldingLotDO lot) {
        lotMapper.insert(lot);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deductLotForReversalAtomically(Long customerId, Long productId, String confirmNo,
                                               BigDecimal sharesToRemove) {
        BigDecimal remainingToDeduct = sharesToRemove;
        List<HoldingLotDO> lots = lotMapper.selectPositiveLotsFifo(customerId, productId);
        for (HoldingLotDO lot : lots) {
            if (confirmNo != null && confirmNo.equals(lot.getConfirmNo())
                    && remainingToDeduct.compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal take = lot.getRemainingShares().min(remainingToDeduct);
                lotMapper.update(null, new LambdaUpdateWrapper<HoldingLotDO>()
                        .eq(HoldingLotDO::getId, lot.getId())
                        .set(HoldingLotDO::getRemainingShares, lot.getRemainingShares().subtract(take)));
                lot.setRemainingShares(lot.getRemainingShares().subtract(take));
                remainingToDeduct = remainingToDeduct.subtract(take);
            }
        }
        for (int i = lots.size() - 1; i >= 0 && remainingToDeduct.compareTo(BigDecimal.ZERO) > 0; i--) {
            HoldingLotDO lot = lots.get(i);
            if (lot.getRemainingShares().compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            BigDecimal take = lot.getRemainingShares().min(remainingToDeduct);
            lotMapper.update(null, new LambdaUpdateWrapper<HoldingLotDO>()
                    .eq(HoldingLotDO::getId, lot.getId())
                    .set(HoldingLotDO::getRemainingShares, lot.getRemainingShares().subtract(take)));
            remainingToDeduct = remainingToDeduct.subtract(take);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public TradeHoldingPort.RedeemFeeEstimate consumeRedeemLotsAtomically(ProductDO product, Long customerId,
                                                                            Long amountFen, BigDecimal redeemShares,
                                                                            LocalDate effectiveRef, long fallbackDays,
                                                                            String operator) {
        List<HoldingLotDO> lots = lotMapper.selectPositiveLotsFifo(customerId, product.getId());
        return evaluateOrConsumeRedeemLots(product, lots, amountFen, redeemShares, effectiveRef, fallbackDays, true, operator);
    }

    public TradeHoldingPort.RedeemFeeEstimate evaluateOrConsumeRedeemLots(ProductDO product, List<HoldingLotDO> lots,
                                                                            Long amountFen, BigDecimal redeemShares,
                                                                            LocalDate effectiveRef, long fallbackDays,
                                                                            boolean commitDeduction, String operator) {
        if (lots.isEmpty()) {
            FeeRateMatch match = productService.resolveRedeemFeeRate(product, fallbackDays);
            FeeCalculator.RedeemBreakdown rb = feeCalculator.calcRedeem(amountFen, match.rate());
            return new TradeHoldingPort.RedeemFeeEstimate(match.rate(), rb.fee(), rb.payout(), match.punitive(), match.remark());
        }

        BigDecimal remainingToTake = redeemShares;
        long allocatedAmountFen = 0L;
        Set<BigDecimal> ratesSeen = new LinkedHashSet<>();
        Set<String> remarksSeen = new LinkedHashSet<>();
        boolean anyPunitive = false;
        long totalFeeFen = 0L;
        FeeRateMatch firstMatch = null;

        for (HoldingLotDO lot : lots) {
            if (remainingToTake.compareTo(BigDecimal.ZERO) <= 0) {
                break;
            }
            BigDecimal lotAvail = lot.getRemainingShares();
            if (lotAvail == null || lotAvail.compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            BigDecimal take = lotAvail.min(remainingToTake);
            long holdingDays = Math.max(0L, ChronoUnit.DAYS.between(lot.getBizDate(), effectiveRef));
            FeeRateMatch match = productService.resolveRedeemFeeRate(product, holdingDays);
            if (firstMatch == null) {
                firstMatch = match;
            }
            ratesSeen.add(match.rate());
            remarksSeen.add(match.remark());
            if (match.punitive()) {
                anyPunitive = true;
            }

            BigDecimal nextRemaining = remainingToTake.subtract(take);
            long segAmountFen = nextRemaining.compareTo(BigDecimal.ZERO) <= 0
                    ? Math.max(0L, amountFen - allocatedAmountFen)
                    : Math.min(amountFen - allocatedAmountFen,
                            MoneyUtil.toFen(MoneyUtil.toYuan(amountFen).multiply(take).divide(redeemShares, 2, RoundingMode.HALF_UP)));
            allocatedAmountFen += segAmountFen;
            totalFeeFen += feeCalculator.calcRedeem(segAmountFen, match.rate()).fee();

            if (commitDeduction) {
                BigDecimal left = lotAvail.subtract(take);
                lotMapper.update(null, new LambdaUpdateWrapper<HoldingLotDO>()
                        .eq(HoldingLotDO::getId, lot.getId())
                        .set(HoldingLotDO::getRemainingShares, left)
                        .set(HoldingLotDO::getUpdater, operator));
            }
            remainingToTake = nextRemaining;
        }

        if (remainingToTake.compareTo(BigDecimal.ZERO) > 0) {
            FeeRateMatch fallback = productService.resolveRedeemFeeRate(product, fallbackDays);
            if (firstMatch == null) {
                firstMatch = fallback;
            }
            ratesSeen.add(fallback.rate());
            remarksSeen.add(fallback.remark());
            if (fallback.punitive()) {
                anyPunitive = true;
            }
            long segAmountFen = Math.max(0L, amountFen - allocatedAmountFen);
            totalFeeFen += feeCalculator.calcRedeem(segAmountFen, fallback.rate()).fee();
        }

        if (ratesSeen.size() == 1 && firstMatch != null) {
            FeeCalculator.RedeemBreakdown exact = feeCalculator.calcRedeem(amountFen, firstMatch.rate());
            return new TradeHoldingPort.RedeemFeeEstimate(
                    firstMatch.rate(), exact.fee(), exact.payout(), anyPunitive, firstMatch.remark());
        }
        totalFeeFen = Math.min(amountFen, totalFeeFen);
        long payoutFen = amountFen - totalFeeFen;
        BigDecimal effectiveRate = BigDecimal.valueOf(totalFeeFen)
                .divide(BigDecimal.valueOf(amountFen), 4, RoundingMode.HALF_UP);
        String combinedRemark = (anyPunitive ? "含惩罚性赎回费·" : "多批次FIFO组合费率·")
                + String.join(" / ", remarksSeen);
        if (combinedRemark.length() > 115) {
            combinedRemark = combinedRemark.substring(0, 115);
        }
        return new TradeHoldingPort.RedeemFeeEstimate(effectiveRate, totalFeeFen, payoutFen, anyPunitive, combinedRemark);
    }

    @Transactional(rollbackFor = Exception.class)
    public void applyChangeAtomically(Long customerId, Long productId, BigDecimal deltaShares,
                                      Long deltaCost, String operator) {
        HoldingDO locked = lockOrCreateInternal(customerId, productId, operator);
        BigDecimal newShares = locked.getShares().add(deltaShares);
        if (newShares.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalStateException(
                    "持仓份额不足: customerId=" + locked.getCustomerId() + ", productId=" + locked.getProductId());
        }
        BigDecimal curFrozen = locked.getFrozenShares() == null ? BigDecimal.ZERO : locked.getFrozenShares();
        long newCost = Math.max(0L, (locked.getCostAmount() == null ? 0L : locked.getCostAmount()) + deltaCost);
        holdingMapper.update(null, new LambdaUpdateWrapper<HoldingDO>()
                .eq(HoldingDO::getId, locked.getId())
                .set(HoldingDO::getShares, newShares)
                .set(HoldingDO::getFrozenShares, curFrozen)
                .set(HoldingDO::getCostAmount, newCost)
                .set(HoldingDO::getUpdater, operator));
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateDividendMethodAtomically(Long customerId, Long productId, Integer dividendMethod, String operator) {
        HoldingDO locked = lockOrCreateInternal(customerId, productId, operator);
        int target = Integer.valueOf(1).equals(dividendMethod) ? 1 : 0;
        holdingMapper.update(null, new LambdaUpdateWrapper<HoldingDO>()
                .eq(HoldingDO::getId, locked.getId())
                .set(HoldingDO::getDividendMethod, target)
                .set(HoldingDO::getUpdater, operator));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void upsertSnapshotsChunkNewTx(List<HoldingSnapshotDO> snaps) {
        for (HoldingSnapshotDO snap : snaps) {
            snapshotMapper.upsertSnapshot(snap);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void freezeForRedeemAtomically(Long customerId, Long productId, BigDecimal freezeShares,
                                          BigDecimal minRedeemShares, BigDecimal minHoldingShares, String operator) {
        HoldingDO locked = holdingMapper.lockByCustomerProduct(customerId, productId);
        if (locked == null) {
            throw ErrorCodeConstants.HOLDING_AVAILABLE_INSUFFICIENT.exception("客户当前未持有该产品份额，无法赎回");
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
        if (remaining.compareTo(BigDecimal.ZERO) > 0 && freezeShares.compareTo(minRedeem) < 0) {
            throw ErrorCodeConstants.ORDER_BELOW_MIN_REDEEM.exception(
                    "低于最低赎回份额（" + minRedeem.setScale(2, RoundingMode.HALF_UP)
                            + " 份），部分赎回请提高金额或选择全部赎回");
        }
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
                .set(HoldingDO::getUpdater, operator));
    }

    @Transactional(rollbackFor = Exception.class)
    public BigDecimal freezeFullAvailableForRedeemAtomically(Long customerId, Long productId, String operator) {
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
                .set(HoldingDO::getUpdater, operator));
        return available;
    }

    @Transactional(rollbackFor = Exception.class)
    public void unfreezeForRedeemAtomically(Long customerId, Long productId,
                                            BigDecimal unfreezeShares, String operator) {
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
                .set(HoldingDO::getUpdater, operator));
    }

    @Transactional(rollbackFor = Exception.class)
    public void clearHoldingForLiquidationAtomically(HoldingDO locked, String operator) {
        BigDecimal frozen = nonNull(locked.getFrozenShares());
        if (frozen.compareTo(BigDecimal.ZERO) > 0) {
            throw new com.sam.invest.common.exception.ServiceException(
                    409, "客户持仓存在在途冻结份额 " + frozen.setScale(2, RoundingMode.HALF_UP) + "，请先完成或撤销在途赎回后再清盘");
        }
        holdingMapper.update(null, new LambdaUpdateWrapper<HoldingDO>()
                .eq(HoldingDO::getId, locked.getId())
                .set(HoldingDO::getShares, BigDecimal.ZERO)
                .set(HoldingDO::getFrozenShares, BigDecimal.ZERO)
                .set(HoldingDO::getCostAmount, 0L)
                .set(HoldingDO::getUpdater, operator));
        lotMapper.update(null, new LambdaUpdateWrapper<HoldingLotDO>()
                .eq(HoldingLotDO::getCustomerId, locked.getCustomerId())
                .eq(HoldingLotDO::getProductId, locked.getProductId())
                .gt(HoldingLotDO::getRemainingShares, BigDecimal.ZERO)
                .set(HoldingLotDO::getRemainingShares, BigDecimal.ZERO));
        locked.setShares(BigDecimal.ZERO);
        locked.setFrozenShares(BigDecimal.ZERO);
        locked.setCostAmount(0L);
        locked.setUpdater(operator);
    }

    private static BigDecimal nonNull(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
