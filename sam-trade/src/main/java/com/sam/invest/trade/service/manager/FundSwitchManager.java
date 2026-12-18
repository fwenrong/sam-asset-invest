package com.sam.invest.trade.service.manager;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.sam.invest.trade.dal.dataobject.FundSwitchOrderDO;
import com.sam.invest.trade.dal.mysql.FundSwitchOrderMapper;
import com.sam.invest.trade.enums.ErrorCodeConstants;
import com.sam.invest.trade.service.port.TradeHoldingPort;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;

/**
 * 基金转换原子事务 Manager：仅承载持仓冻结/解冻与转换单状态机的最小原子 DB 操作。
 */
@Component
@RequiredArgsConstructor
public class FundSwitchManager {

    private static final String STATUS_SUBMIT = "SUBMIT";
    private static final String STATUS_CONFIRMED = "CONFIRMED";
    private static final String STATUS_CANCELLED = "CANCELLED";
    private static final int SHARES_SCALE = 2;

    private final FundSwitchOrderMapper switchOrderMapper;
    private final TradeHoldingPort holdingPort;

    @Transactional(rollbackFor = Exception.class)
    public FundSwitchOrderDO createSwitchAtomically(FundSwitchOrderDO order,
                                                    int switchMode,
                                                    BigDecimal minRedeemShares,
                                                    BigDecimal minHoldingShares,
                                                    String clientReqId) {
        BigDecimal requestedShares = null;
        if (switchMode == 1) {
            if (order.getSwitchShares() == null) {
                order.setSwitchShares(BigDecimal.ZERO);
            }
            if (order.getFrozenShares() == null) {
                order.setFrozenShares(BigDecimal.ZERO);
            }
        } else {
            requestedShares = order.getSwitchShares().setScale(SHARES_SCALE, RoundingMode.HALF_UP);
            order.setSwitchShares(requestedShares);
            order.setFrozenShares(requestedShares);
        }

        // 先落库抢占 clientReqId 幂等键，再冻结持仓，避免并发重放误冻结或抛 500
        try {
            switchOrderMapper.insert(order);
        } catch (DuplicateKeyException ex) {
            if (StringUtils.hasText(clientReqId)) {
                FundSwitchOrderDO dup = switchOrderMapper.selectByClientReqId(clientReqId);
                if (dup != null) {
                    return dup;
                }
            }
            throw ex;
        }

        BigDecimal frozenShares;
        if (switchMode == 1) {
            frozenShares = holdingPort.freezeFullAvailableForRedeem(order.getCustomerId(), order.getFromProductId());
            if (frozenShares.compareTo(BigDecimal.ZERO) <= 0) {
                throw ErrorCodeConstants.HOLDING_AVAILABLE_INSUFFICIENT.exception("当前可用持仓份额为 0，无法全额转出");
            }
            order.setSwitchShares(frozenShares);
            order.setFrozenShares(frozenShares);
            switchOrderMapper.update(null, new LambdaUpdateWrapper<FundSwitchOrderDO>()
                    .eq(FundSwitchOrderDO::getId, order.getId())
                    .set(FundSwitchOrderDO::getSwitchShares, frozenShares)
                    .set(FundSwitchOrderDO::getFrozenShares, frozenShares));
        } else {
            frozenShares = requestedShares;
            holdingPort.freezeForRedeem(order.getCustomerId(), order.getFromProductId(), frozenShares,
                    minRedeemShares, minHoldingShares);
        }
        return order;
    }

    @Transactional(rollbackFor = Exception.class)
    public void cancelSwitchAtomically(FundSwitchOrderDO order, String reason) {
        int rows = switchOrderMapper.update(null, new LambdaUpdateWrapper<FundSwitchOrderDO>()
                .eq(FundSwitchOrderDO::getId, order.getId())
                .eq(FundSwitchOrderDO::getStatus, STATUS_SUBMIT)
                .set(FundSwitchOrderDO::getStatus, STATUS_CANCELLED)
                .set(FundSwitchOrderDO::getFrozenShares, BigDecimal.ZERO)
                .set(FundSwitchOrderDO::getCancelReason, StringUtils.hasText(reason) ? reason : "人工撤单"));
        if (rows == 0) {
            throw ErrorCodeConstants.SWITCH_STATUS_INVALID.exception();
        }
        BigDecimal frozen = order.getFrozenShares();
        if (frozen != null && frozen.compareTo(BigDecimal.ZERO) > 0) {
            holdingPort.unfreezeForRedeem(order.getCustomerId(), order.getFromProductId(), frozen);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void markConfirmedAtomically(Long switchId, LocalDate confirmDate, BigDecimal fromNav, BigDecimal toNav,
                                        Long outAmount, Long outFee, Long inFee, Long inNetAmount,
                                        BigDecimal inShares, String feeRemark, String operator) {
        int rows = switchOrderMapper.update(null, new LambdaUpdateWrapper<FundSwitchOrderDO>()
                .eq(FundSwitchOrderDO::getId, switchId)
                .eq(FundSwitchOrderDO::getStatus, STATUS_SUBMIT)
                .set(FundSwitchOrderDO::getStatus, STATUS_CONFIRMED)
                .set(FundSwitchOrderDO::getFrozenShares, BigDecimal.ZERO)
                .set(FundSwitchOrderDO::getConfirmDate, confirmDate)
                .set(FundSwitchOrderDO::getFromNav, fromNav)
                .set(FundSwitchOrderDO::getToNav, toNav)
                .set(FundSwitchOrderDO::getOutAmount, outAmount)
                .set(FundSwitchOrderDO::getOutFee, outFee)
                .set(FundSwitchOrderDO::getInFee, inFee)
                .set(FundSwitchOrderDO::getInNetAmount, inNetAmount)
                .set(FundSwitchOrderDO::getInShares, inShares)
                .set(FundSwitchOrderDO::getFeeRemark, feeRemark)
                .set(FundSwitchOrderDO::getUpdater, operator));
        if (rows == 0) {
            throw ErrorCodeConstants.SWITCH_STATUS_INVALID.exception();
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateConfirmForNavCorrectionAtomically(Long switchId, BigDecimal fromNav, BigDecimal toNav,
                                                        Long outAmount, Long outFee, Long inFee, Long inNetAmount,
                                                        BigDecimal inShares, String feeRemark, String operator) {
        int rows = switchOrderMapper.update(null, new LambdaUpdateWrapper<FundSwitchOrderDO>()
                .eq(FundSwitchOrderDO::getId, switchId)
                .eq(FundSwitchOrderDO::getStatus, STATUS_CONFIRMED)
                .set(fromNav != null, FundSwitchOrderDO::getFromNav, fromNav)
                .set(toNav != null, FundSwitchOrderDO::getToNav, toNav)
                .set(outAmount != null, FundSwitchOrderDO::getOutAmount, outAmount)
                .set(outFee != null, FundSwitchOrderDO::getOutFee, outFee)
                .set(inFee != null, FundSwitchOrderDO::getInFee, inFee)
                .set(inNetAmount != null, FundSwitchOrderDO::getInNetAmount, inNetAmount)
                .set(inShares != null, FundSwitchOrderDO::getInShares, inShares)
                .set(feeRemark != null, FundSwitchOrderDO::getFeeRemark, feeRemark)
                .set(FundSwitchOrderDO::getUpdater, operator));
        if (rows == 0) {
            throw ErrorCodeConstants.SWITCH_STATUS_INVALID.exception();
        }
    }
}
