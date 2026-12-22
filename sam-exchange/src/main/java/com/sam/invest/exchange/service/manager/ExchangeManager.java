package com.sam.invest.exchange.service.manager;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.customer.service.CustomerFundAccountService;
import com.sam.invest.exchange.controller.vo.ExchangeExecutionReportReqVO;
import com.sam.invest.exchange.dal.dataobject.ExchangeClearingReconDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeCorporateActionDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeEtfPcfDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeExecutionDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeMarketSessionDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeOrderDO;
import com.sam.invest.exchange.dal.dataobject.ExchangePositionDO;
import com.sam.invest.exchange.dal.dataobject.ExchangePositionLotDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeQuoteSnapshotDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeSecurityDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeShareholderAccountDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeSpecialOrderDO;
import com.sam.invest.exchange.dal.mysql.ExchangeClearingReconMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeCorporateActionMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeEtfPcfMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeExecutionMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeMarketSessionMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeOrderMapper;
import com.sam.invest.exchange.dal.mysql.ExchangePositionLotMapper;
import com.sam.invest.exchange.dal.mysql.ExchangePositionMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeQuoteSnapshotMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeSecurityMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeShareholderAccountMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeSpecialOrderMapper;
import com.sam.invest.exchange.enums.ErrorCodeConstants;
import com.sam.invest.exchange.fee.ExchangeFeeCalculator;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 场内证券主数据、行情快照与盘前冻结最小原子事务边界。
 */
@Component
@RequiredArgsConstructor
public class ExchangeManager {

    private final ExchangeSecurityMapper securityMapper;
    private final ExchangeShareholderAccountMapper shareholderMapper;
    private final ExchangeMarketSessionMapper sessionMapper;
    private final ExchangeQuoteSnapshotMapper quoteMapper;
    private final ExchangePositionMapper positionMapper;
    private final ExchangePositionLotMapper lotMapper;
    private final ExchangeOrderMapper orderMapper;
    private final ExchangeExecutionMapper executionMapper;
    private final ExchangeClearingReconMapper reconMapper;
    private final ExchangeCorporateActionMapper corporateActionMapper;
    private final ExchangeEtfPcfMapper etfPcfMapper;
    private final ExchangeSpecialOrderMapper specialOrderMapper;
    private final ExchangeFeeCalculator feeCalculator;
    private final CustomerFundAccountService customerFundAccountService;

    @Transactional(rollbackFor = Exception.class)
    public Long saveSecurityAtomically(ExchangeSecurityDO entity) {
        if (entity.getId() == null) {
            securityMapper.insert(entity);
        } else {
            securityMapper.updateById(entity);
        }
        return entity.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateSecurityStatusAtomically(Long id, Integer status, String operator) {
        int rows = securityMapper.update(null, new LambdaUpdateWrapper<ExchangeSecurityDO>()
                .eq(ExchangeSecurityDO::getId, id)
                .set(ExchangeSecurityDO::getStatus, status)
                .set(ExchangeSecurityDO::getUpdater, operator));
        if (rows == 0) {
            throw ErrorCodeConstants.SECURITY_NOT_EXISTS.exception();
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public Long saveShareholderAtomically(ExchangeShareholderAccountDO entity) {
        if (entity.getId() == null) {
            shareholderMapper.insert(entity);
        } else {
            shareholderMapper.updateById(entity);
        }
        return entity.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateShareholderStatusAtomically(Long id, Integer status, String operator) {
        int rows = shareholderMapper.update(null, new LambdaUpdateWrapper<ExchangeShareholderAccountDO>()
                .eq(ExchangeShareholderAccountDO::getId, id)
                .set(ExchangeShareholderAccountDO::getStatus, status)
                .set(ExchangeShareholderAccountDO::getUpdater, operator));
        if (rows == 0) {
            throw ErrorCodeConstants.SHAREHOLDER_NOT_EXISTS.exception();
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public Long saveSessionAtomically(ExchangeMarketSessionDO entity) {
        if (entity.getId() == null) {
            sessionMapper.insert(entity);
        } else {
            sessionMapper.updateById(entity);
        }
        return entity.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public ExchangeQuoteSnapshotDO saveQuoteSnapshotAtomically(ExchangeQuoteSnapshotDO snap) {
        if (snap.getId() == null) {
            quoteMapper.insert(snap);
        } else {
            quoteMapper.updateById(snap);
        }
        return snap;
    }

    /**
     * 买入委托原子提交：冻结资金账户可用余额并落库委托单。
     */
    @Transactional(rollbackFor = Exception.class)
    public ExchangeOrderDO submitBuyOrderAtomically(ExchangeOrderDO order, Long preferredAccountId) {
        Long accountId = customerFundAccountService.freezeForPurchase(
                order.getCustomerId(), preferredAccountId, order.getFrozenAmountFen(), order.getOrderNo());
        order.setFundAccountId(accountId);
        orderMapper.insert(order);
        return order;
    }

    /**
     * 卖出委托原子提交：行锁扣减可卖持仓、增加在途卖出冻结并落库委托单。
     */
    @Transactional(rollbackFor = Exception.class)
    public ExchangeOrderDO submitSellOrderAtomically(ExchangeOrderDO order, String operator) {
        ExchangePositionDO pos = positionMapper.selectForUpdate(
                order.getCustomerId(), order.getShareholderId(), order.getExchange(), order.getSecurityCode());
        if (pos == null || pos.getAvailableQty() == null || pos.getAvailableQty() < order.getQty()) {
            throw ErrorCodeConstants.POSITION_INSUFFICIENT.exception();
        }
        long nextAvail = pos.getAvailableQty() - order.getQty();
        long nextFrozen = (pos.getFrozenSellQty() != null ? pos.getFrozenSellQty() : 0L) + order.getQty();
        positionMapper.update(null, new LambdaUpdateWrapper<ExchangePositionDO>()
                .eq(ExchangePositionDO::getId, pos.getId())
                .set(ExchangePositionDO::getAvailableQty, nextAvail)
                .set(ExchangePositionDO::getFrozenSellQty, nextFrozen)
                .set(ExchangePositionDO::getUpdater, operator));
        orderMapper.insert(order);
        return order;
    }

    /**
     * 场内撤单原子提交：条件守卫流转至 CANCELED 并解冻剩余资金或可卖证券。
     */
    @Transactional(rollbackFor = Exception.class)
    public void cancelOrderAtomically(ExchangeOrderDO order, String operator) {
        String targetStatus = (order.getFilledQty() != null && order.getFilledQty() > 0) ? "PART_CANCELED" : "CANCELED";
        int rows = orderMapper.update(null, new LambdaUpdateWrapper<ExchangeOrderDO>()
                .eq(ExchangeOrderDO::getId, order.getId())
                .in(ExchangeOrderDO::getStatus, "PENDING_NEW", "NEW", "PART_FILLED")
                .set(ExchangeOrderDO::getStatus, targetStatus)
                .set(ExchangeOrderDO::getFrozenAmountFen, 0L)
                .set(ExchangeOrderDO::getFrozenQty, 0L)
                .set(ExchangeOrderDO::getUpdater, operator));
        if (rows == 0) {
            throw ErrorCodeConstants.ORDER_STATUS_CONFLICT.exception();
        }
        releaseRemainingFrozen(order, operator, "场内撤单解冻");
    }

    /**
     * 报盘已受理：PENDING_NEW → NEW，回写券商侧委托号与通道信息。
     */
    @Transactional(rollbackFor = Exception.class)
    public void markOrderBrokerAckAtomically(
            Long orderId, String brokerChannel, String brokerOrderId, LocalDateTime sentTime, String operator) {
        orderMapper.update(null, new LambdaUpdateWrapper<ExchangeOrderDO>()
                .eq(ExchangeOrderDO::getId, orderId)
                .eq(ExchangeOrderDO::getStatus, "PENDING_NEW")
                .set(ExchangeOrderDO::getStatus, "NEW")
                .set(ExchangeOrderDO::getBrokerChannel, brokerChannel)
                .set(ExchangeOrderDO::getBrokerOrderId, brokerOrderId)
                .set(ExchangeOrderDO::getSentTime, sentTime)
                .set(ExchangeOrderDO::getUpdater, operator));
    }

    /**
     * 报盘直接拒单：PENDING_NEW/NEW → REJECTED，并全额解冻资金或可卖持仓。
     */
    @Transactional(rollbackFor = Exception.class)
    public void rejectPendingOrderAtomically(Long orderId, String rejectReason, String operator) {
        ExchangeOrderDO order = orderMapper.selectForUpdate(orderId);
        if (order == null || (!"PENDING_NEW".equals(order.getStatus()) && !"NEW".equals(order.getStatus()))) {
            return;
        }
        orderMapper.update(null, new LambdaUpdateWrapper<ExchangeOrderDO>()
                .eq(ExchangeOrderDO::getId, orderId)
                .in(ExchangeOrderDO::getStatus, "PENDING_NEW", "NEW")
                .set(ExchangeOrderDO::getStatus, "REJECTED")
                .set(ExchangeOrderDO::getRejectReason, rejectReason)
                .set(ExchangeOrderDO::getFrozenAmountFen, 0L)
                .set(ExchangeOrderDO::getFrozenQty, 0L)
                .set(ExchangeOrderDO::getUpdater, operator));
        releaseRemainingFrozen(order, operator, "场内报盘拒单解冻");
    }

    /**
     * 成交/撤单/废单回报原子处理：基于 (broker_order_id, exec_id) 幂等防重，支持乱序回报与比例/终态释放。
     */
    @Transactional(rollbackFor = Exception.class)
    public ExchangeExecutionDO applyExecutionAtomically(
            Long orderId, ExchangeExecutionReportReqVO reqVO, boolean tPlusZero, String operator) {
        return applyExecutionAtomically(orderId, reqVO, tPlusZero, "STOCK", operator);
    }

    @Transactional(rollbackFor = Exception.class)
    public ExchangeExecutionDO applyExecutionAtomically(
            Long orderId, ExchangeExecutionReportReqVO reqVO, boolean tPlusZero, String securityType, String operator) {
        ExchangeExecutionDO existed = executionMapper.selectOne(new LambdaQueryWrapper<ExchangeExecutionDO>()
                .eq(ExchangeExecutionDO::getBrokerOrderId, reqVO.getBrokerOrderId())
                .eq(ExchangeExecutionDO::getExecId, reqVO.getExecId())
                .last("LIMIT 1"));
        if (existed != null) {
            return existed;
        }

        ExchangeOrderDO order = orderMapper.selectForUpdate(orderId);
        if (order == null) {
            throw ErrorCodeConstants.ORDER_NOT_EXISTS.exception();
        }
        // 双重幂等检查 + 插入唯一约束防并发重放
        existed = executionMapper.selectOne(new LambdaQueryWrapper<ExchangeExecutionDO>()
                .eq(ExchangeExecutionDO::getBrokerOrderId, reqVO.getBrokerOrderId())
                .eq(ExchangeExecutionDO::getExecId, reqVO.getExecId())
                .last("LIMIT 1"));
        if (existed != null) {
            return existed;
        }

        String execType = reqVO.getExecType().trim().toUpperCase();
        long execQty = reqVO.getExecQty() != null ? reqVO.getExecQty() : 0L;
        BigDecimal execPrice = reqVO.getExecPrice() != null ? reqVO.getExecPrice() : BigDecimal.ZERO;
        ExchangeFeeCalculator.FeeBreakdown fee = "TRADE".equals(execType)
                ? feeCalculator.calculate(order.getExchange(), securityType, order.getSide(), execPrice, execQty)
                : new ExchangeFeeCalculator.FeeBreakdown(0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L);
        long execAmountFen = fee.execAmountFen();

        ExchangeExecutionDO exec = new ExchangeExecutionDO();
        exec.setOrderId(order.getId());
        exec.setOrderNo(order.getOrderNo());
        exec.setBrokerOrderId(reqVO.getBrokerOrderId());
        exec.setExecId(reqVO.getExecId());
        exec.setExecType(execType);
        exec.setCustomerId(order.getCustomerId());
        exec.setShareholderId(order.getShareholderId());
        exec.setExchange(order.getExchange());
        exec.setSecurityCode(order.getSecurityCode());
        exec.setSide(order.getSide());
        exec.setExecPrice(execPrice);
        exec.setExecQty(execQty);
        exec.setExecAmountFen(execAmountFen);
        exec.setCommissionFen(fee.commissionFen());
        exec.setStampDutyFen(fee.stampDutyFen());
        exec.setTransferFeeFen(fee.transferFeeFen());
        exec.setHandlingFeeFen(fee.handlingFeeFen());
        exec.setSecMgmtFeeFen(fee.secMgmtFeeFen());
        exec.setTotalFeeFen(fee.totalFeeFen());
        exec.setNetAmountFen(fee.netAmountFen());
        exec.setRealizedPnlFen(0L);
        exec.setExecTime(reqVO.getExecTime() != null ? reqVO.getExecTime() : LocalDateTime.now());
        exec.setRawPayload(reqVO.getRawPayload());
        exec.setCreator(operator);
        exec.setUpdater(operator);

        try {
            executionMapper.insert(exec);
        } catch (DuplicateKeyException dup) {
            ExchangeExecutionDO dupExisted = executionMapper.selectOne(new LambdaQueryWrapper<ExchangeExecutionDO>()
                    .eq(ExchangeExecutionDO::getBrokerOrderId, reqVO.getBrokerOrderId())
                    .eq(ExchangeExecutionDO::getExecId, reqVO.getExecId())
                    .last("LIMIT 1"));
            if (dupExisted != null) {
                return dupExisted;
            }
            throw dup;
        }

        if ("TRADE".equals(execType)) {
            if (execQty <= 0 || execPrice.compareTo(BigDecimal.ZERO) <= 0) {
                throw ErrorCodeConstants.EXECUTION_REPORT_INVALID.exception();
            }
            long oldFilledQty = order.getFilledQty() != null ? order.getFilledQty() : 0L;
            long newFilledQty = oldFilledQty + execQty;
            if (newFilledQty > order.getQty()) {
                throw ErrorCodeConstants.EXECUTION_QTY_EXCEEDED.exception();
            }
            long oldFilledAmt = order.getFilledAmountFen() != null ? order.getFilledAmountFen() : 0L;
            long newFilledAmt = oldFilledAmt + execAmountFen;
            BigDecimal avgFillPrice = MoneyUtil.toYuan(newFilledAmt)
                    .divide(BigDecimal.valueOf(newFilledQty), 4, RoundingMode.HALF_UP);

            String nextStatus;
            if (newFilledQty >= order.getQty()) {
                nextStatus = "FILLED";
            } else if ("CANCELED".equals(order.getStatus()) || "PART_CANCELED".equals(order.getStatus())) {
                // 乱序处理：撤单回报先到、迟到成交后到
                nextStatus = "PART_CANCELED";
            } else {
                nextStatus = "PART_FILLED";
            }

            long nextFrozenFen = order.getFrozenAmountFen() != null ? order.getFrozenAmountFen() : 0L;
            long nextFrozenQty = order.getFrozenQty() != null ? order.getFrozenQty() : 0L;

            if ("BUY".equals(order.getSide())) {
                long deductFen = Math.min(execAmountFen, nextFrozenFen);
                if (deductFen > 0 && order.getFundAccountId() != null) {
                    customerFundAccountService.deductFrozenForPurchase(
                            order.getFundAccountId(), deductFen, order.getOrderNo(), reqVO.getExecId());
                }
                nextFrozenFen -= deductFen;
                if ("FILLED".equals(nextStatus) && nextFrozenFen > 0 && order.getFundAccountId() != null) {
                    customerFundAccountService.unfreezeForPurchase(
                            order.getFundAccountId(), nextFrozenFen, order.getOrderNo(), "场内全成释放多余冻结资金");
                    nextFrozenFen = 0L;
                }
                creditBuyPosition(order, execQty, execPrice, fee.totalFeeFen(), reqVO.getExecId(), tPlusZero, operator);
            } else if ("SELL".equals(order.getSide())) {
                ExchangePositionDO pos = positionMapper.selectForUpdate(
                        order.getCustomerId(), order.getShareholderId(), order.getExchange(), order.getSecurityCode());
                long realizedPnlFen = 0L;
                if (pos != null) {
                    long curFrozenSell = pos.getFrozenSellQty() != null ? pos.getFrozenSellQty() : 0L;
                    long curTotal = pos.getTotalQty() != null ? pos.getTotalQty() : 0L;
                    long release = Math.min(execQty, curFrozenSell);
                    long nextTotal = Math.max(0L, curTotal - execQty);

                    long fifoCostFen = consumeLotsFifo(pos, execQty, operator);
                    BigDecimal avgCostVal = pos.getAvgCost() != null ? pos.getAvgCost() : BigDecimal.ZERO;
                    long weightedCostFen = MoneyUtil.toFen(avgCostVal.multiply(BigDecimal.valueOf(execQty)));
                    long costFen = "FIFO".equalsIgnoreCase(pos.getCostMethod()) ? fifoCostFen : weightedCostFen;
                    realizedPnlFen = execAmountFen - costFen - fee.totalFeeFen();
                    long nextRealized = (pos.getRealizedPnlFen() != null ? pos.getRealizedPnlFen() : 0L) + realizedPnlFen;
                    long nextTotalFee = (pos.getTotalFeeFen() != null ? pos.getTotalFeeFen() : 0L) + fee.totalFeeFen();
                    BigDecimal nextAvgCost = nextTotal == 0L
                            ? BigDecimal.ZERO
                            : ("FIFO".equalsIgnoreCase(pos.getCostMethod()) ? calcRemainingLotsAvgCost(pos) : avgCostVal);

                    positionMapper.update(null, new LambdaUpdateWrapper<ExchangePositionDO>()
                            .eq(ExchangePositionDO::getId, pos.getId())
                            .set(ExchangePositionDO::getFrozenSellQty, curFrozenSell - release)
                            .set(ExchangePositionDO::getTotalQty, nextTotal)
                            .set(ExchangePositionDO::getAvgCost, nextAvgCost)
                            .set(ExchangePositionDO::getRealizedPnlFen, nextRealized)
                            .set(ExchangePositionDO::getTotalFeeFen, nextTotalFee)
                            .set(ExchangePositionDO::getUpdater, operator));
                }
                exec.setRealizedPnlFen(realizedPnlFen);
                executionMapper.update(null, new LambdaUpdateWrapper<ExchangeExecutionDO>()
                        .eq(ExchangeExecutionDO::getId, exec.getId())
                        .set(ExchangeExecutionDO::getRealizedPnlFen, realizedPnlFen));

                nextFrozenQty = Math.max(0L, nextFrozenQty - execQty);
                long inflowFen = Math.max(0L, fee.netAmountFen());
                if (inflowFen > 0) {
                    customerFundAccountService.creditInflow(
                            order.getCustomerId(), order.getFundAccountId(), "EX_SELL",
                            inflowFen, order.getOrderNo(), reqVO.getExecId(), "场内卖出净清算入账");
                }
            }

            orderMapper.update(null, new LambdaUpdateWrapper<ExchangeOrderDO>()
                    .eq(ExchangeOrderDO::getId, order.getId())
                    .set(ExchangeOrderDO::getFilledQty, newFilledQty)
                    .set(ExchangeOrderDO::getFilledAmountFen, newFilledAmt)
                    .set(ExchangeOrderDO::getAvgFillPrice, avgFillPrice)
                    .set(ExchangeOrderDO::getFrozenAmountFen, nextFrozenFen)
                    .set(ExchangeOrderDO::getFrozenQty, nextFrozenQty)
                    .set(ExchangeOrderDO::getStatus, nextStatus)
                    .set(ExchangeOrderDO::getUpdater, operator));
        } else if ("CANCELED".equals(execType) || "PART_CANCELED".equals(execType)) {
            if (!"FILLED".equals(order.getStatus())) {
                String nextStatus = (order.getFilledQty() != null && order.getFilledQty() > 0) ? "PART_CANCELED" : "CANCELED";
                orderMapper.update(null, new LambdaUpdateWrapper<ExchangeOrderDO>()
                        .eq(ExchangeOrderDO::getId, order.getId())
                        .set(ExchangeOrderDO::getStatus, nextStatus)
                        .set(ExchangeOrderDO::getFrozenAmountFen, 0L)
                        .set(ExchangeOrderDO::getFrozenQty, 0L)
                        .set(ExchangeOrderDO::getUpdater, operator));
                releaseRemainingFrozen(order, operator, "场内撤单回报释放");
            }
        } else if ("REJECTED".equals(execType)) {
            if (order.getFilledQty() == null || order.getFilledQty() == 0) {
                orderMapper.update(null, new LambdaUpdateWrapper<ExchangeOrderDO>()
                        .eq(ExchangeOrderDO::getId, order.getId())
                        .set(ExchangeOrderDO::getStatus, "REJECTED")
                        .set(ExchangeOrderDO::getRejectReason, reqVO.getReason())
                        .set(ExchangeOrderDO::getFrozenAmountFen, 0L)
                        .set(ExchangeOrderDO::getFrozenQty, 0L)
                        .set(ExchangeOrderDO::getUpdater, operator));
                releaseRemainingFrozen(order, operator, "场内拒单回报解冻");
            }
        } else {
            throw ErrorCodeConstants.EXECUTION_REPORT_INVALID.exception();
        }
        return exec;
    }

    private void creditBuyPosition(
            ExchangeOrderDO order, long execQty, BigDecimal execPrice, long feeFen, String execId, boolean tPlusZero, String operator) {
        ExchangePositionDO pos = positionMapper.selectForUpdate(
                order.getCustomerId(), order.getShareholderId(), order.getExchange(), order.getSecurityCode());
        Long positionId;
        if (pos == null) {
            ExchangePositionDO created = new ExchangePositionDO();
            created.setCustomerId(order.getCustomerId());
            created.setShareholderId(order.getShareholderId());
            created.setExchange(order.getExchange());
            created.setSecurityCode(order.getSecurityCode());
            created.setTotalQty(execQty);
            created.setAvailableQty(tPlusZero ? execQty : 0L);
            created.setTodayBoughtQty(tPlusZero ? 0L : execQty);
            created.setFrozenSellQty(0L);
            created.setAvgCost(execPrice);
            created.setCostMethod("WEIGHTED_AVG");
            created.setRealizedPnlFen(0L);
            created.setTotalFeeFen(feeFen);
            created.setOrgCode(order.getOrgCode());
            created.setBookCode(order.getBookCode());
            created.setCreator(operator);
            created.setUpdater(operator);
            positionMapper.insert(created);
            positionId = created.getId();
        } else {
            positionId = pos.getId();
            long oldTotal = pos.getTotalQty() != null ? pos.getTotalQty() : 0L;
            long newTotal = oldTotal + execQty;
            BigDecimal oldCostAmt = (pos.getAvgCost() != null ? pos.getAvgCost() : BigDecimal.ZERO)
                    .multiply(BigDecimal.valueOf(oldTotal));
            BigDecimal newCostAmt = execPrice.multiply(BigDecimal.valueOf(execQty));
            BigDecimal nextAvgCost = newTotal > 0
                    ? oldCostAmt.add(newCostAmt).divide(BigDecimal.valueOf(newTotal), 4, RoundingMode.HALF_UP)
                    : execPrice;
            long nextAvail = (pos.getAvailableQty() != null ? pos.getAvailableQty() : 0L) + (tPlusZero ? execQty : 0L);
            long nextToday = (pos.getTodayBoughtQty() != null ? pos.getTodayBoughtQty() : 0L) + (tPlusZero ? 0L : execQty);
            long nextFee = (pos.getTotalFeeFen() != null ? pos.getTotalFeeFen() : 0L) + feeFen;
            positionMapper.update(null, new LambdaUpdateWrapper<ExchangePositionDO>()
                    .eq(ExchangePositionDO::getId, pos.getId())
                    .set(ExchangePositionDO::getTotalQty, newTotal)
                    .set(ExchangePositionDO::getAvailableQty, nextAvail)
                    .set(ExchangePositionDO::getTodayBoughtQty, nextToday)
                    .set(ExchangePositionDO::getAvgCost, nextAvgCost)
                    .set(ExchangePositionDO::getTotalFeeFen, nextFee)
                    .set(ExchangePositionDO::getUpdater, operator));
        }

        ExchangePositionLotDO lot = new ExchangePositionLotDO();
        lot.setPositionId(positionId != null ? positionId : 0L);
        lot.setCustomerId(order.getCustomerId());
        lot.setShareholderId(order.getShareholderId());
        lot.setExchange(order.getExchange());
        lot.setSecurityCode(order.getSecurityCode());
        lot.setOrderNo(order.getOrderNo());
        lot.setExecId(execId);
        lot.setBuyDate(order.getTradeDate() != null ? order.getTradeDate() : LocalDate.now());
        lot.setOrigQty(execQty);
        lot.setRemainQty(execQty);
        lot.setCostPrice(execPrice);
        lot.setFeeFen(feeFen);
        lot.setOrgCode(order.getOrgCode());
        lot.setBookCode(order.getBookCode());
        lot.setCreator(operator);
        lot.setUpdater(operator);
        lotMapper.insert(lot);
    }

    private long consumeLotsFifo(ExchangePositionDO pos, long sellQty, String operator) {
        List<ExchangePositionLotDO> lots = lotMapper.selectList(new LambdaQueryWrapper<ExchangePositionLotDO>()
                .eq(ExchangePositionLotDO::getCustomerId, pos.getCustomerId())
                .eq(ExchangePositionLotDO::getShareholderId, pos.getShareholderId())
                .eq(ExchangePositionLotDO::getExchange, pos.getExchange())
                .eq(ExchangePositionLotDO::getSecurityCode, pos.getSecurityCode())
                .gt(ExchangePositionLotDO::getRemainQty, 0L)
                .orderByAsc(ExchangePositionLotDO::getId));
        long remaining = sellQty;
        long costFen = 0L;
        for (ExchangePositionLotDO lot : lots) {
            if (remaining <= 0) {
                break;
            }
            long lotRem = lot.getRemainQty() != null ? lot.getRemainQty() : 0L;
            long take = Math.min(remaining, lotRem);
            if (take > 0) {
                costFen += MoneyUtil.toFen(lot.getCostPrice().multiply(BigDecimal.valueOf(take)));
                lotMapper.update(null, new LambdaUpdateWrapper<ExchangePositionLotDO>()
                        .eq(ExchangePositionLotDO::getId, lot.getId())
                        .set(ExchangePositionLotDO::getRemainQty, lotRem - take)
                        .set(ExchangePositionLotDO::getUpdater, operator));
                remaining -= take;
            }
        }
        if (remaining > 0 && pos.getAvgCost() != null) {
            costFen += MoneyUtil.toFen(pos.getAvgCost().multiply(BigDecimal.valueOf(remaining)));
        }
        return costFen;
    }

    private BigDecimal calcRemainingLotsAvgCost(ExchangePositionDO pos) {
        List<ExchangePositionLotDO> lots = lotMapper.selectList(new LambdaQueryWrapper<ExchangePositionLotDO>()
                .eq(ExchangePositionLotDO::getCustomerId, pos.getCustomerId())
                .eq(ExchangePositionLotDO::getShareholderId, pos.getShareholderId())
                .eq(ExchangePositionLotDO::getExchange, pos.getExchange())
                .eq(ExchangePositionLotDO::getSecurityCode, pos.getSecurityCode())
                .gt(ExchangePositionLotDO::getRemainQty, 0L));
        long totalRem = 0L;
        BigDecimal totalAmt = BigDecimal.ZERO;
        for (ExchangePositionLotDO lot : lots) {
            long rem = lot.getRemainQty() != null ? lot.getRemainQty() : 0L;
            totalRem += rem;
            totalAmt = totalAmt.add(lot.getCostPrice().multiply(BigDecimal.valueOf(rem)));
        }
        if (totalRem <= 0) {
            return pos.getAvgCost() != null ? pos.getAvgCost() : BigDecimal.ZERO;
        }
        return totalAmt.divide(BigDecimal.valueOf(totalRem), 4, RoundingMode.HALF_UP);
    }

    @Transactional(rollbackFor = Exception.class)
    public void switchPositionCostMethodAtomically(Long positionId, String costMethod, String operator) {
        ExchangePositionDO pos = positionMapper.selectById(positionId);
        if (pos == null) {
            throw ErrorCodeConstants.POSITION_NOT_EXISTS.exception();
        }
        BigDecimal nextAvg = "FIFO".equals(costMethod) ? calcRemainingLotsAvgCost(pos) : pos.getAvgCost();
        positionMapper.update(null, new LambdaUpdateWrapper<ExchangePositionDO>()
                .eq(ExchangePositionDO::getId, positionId)
                .set(ExchangePositionDO::getCostMethod, costMethod)
                .set(ExchangePositionDO::getAvgCost, nextAvg)
                .set(ExchangePositionDO::getUpdater, operator));
    }

    @Transactional(rollbackFor = Exception.class)
    public int releaseTPlusOnePositionsAtomically(String exchange, String operator) {
        List<ExchangePositionDO> candidates = positionMapper.selectList(new LambdaQueryWrapper<ExchangePositionDO>()
                .eq(exchange != null, ExchangePositionDO::getExchange, exchange)
                .gt(ExchangePositionDO::getTodayBoughtQty, 0L));
        int count = 0;
        for (ExchangePositionDO item : candidates) {
            ExchangePositionDO locked = positionMapper.selectForUpdate(
                    item.getCustomerId(), item.getShareholderId(), item.getExchange(), item.getSecurityCode());
            if (locked != null && locked.getTodayBoughtQty() != null && locked.getTodayBoughtQty() > 0) {
                long nextAvail = (locked.getAvailableQty() != null ? locked.getAvailableQty() : 0L)
                        + locked.getTodayBoughtQty();
                positionMapper.update(null, new LambdaUpdateWrapper<ExchangePositionDO>()
                        .eq(ExchangePositionDO::getId, locked.getId())
                        .set(ExchangePositionDO::getAvailableQty, nextAvail)
                        .set(ExchangePositionDO::getTodayBoughtQty, 0L)
                        .set(ExchangePositionDO::getUpdater, operator));
                count++;
            }
        }
        return count;
    }

    @Transactional(rollbackFor = Exception.class)
    public ExchangeClearingReconDO saveClearingReconAtomically(ExchangeClearingReconDO recon) {
        ExchangeClearingReconDO existed = reconMapper.selectOne(new LambdaQueryWrapper<ExchangeClearingReconDO>()
                .eq(ExchangeClearingReconDO::getTradeDate, recon.getTradeDate())
                .eq(ExchangeClearingReconDO::getExchange, recon.getExchange())
                .last("LIMIT 1"));
        if (existed == null) {
            reconMapper.insert(recon);
            return recon;
        }
        recon.setId(existed.getId());
        reconMapper.updateById(recon);
        return recon;
    }

    private void releaseRemainingFrozen(ExchangeOrderDO order, String operator, String remark) {
        if ("BUY".equals(order.getSide()) && order.getFundAccountId() != null
                && order.getFrozenAmountFen() != null && order.getFrozenAmountFen() > 0) {
            customerFundAccountService.unfreezeForPurchase(
                    order.getFundAccountId(), order.getFrozenAmountFen(), order.getOrderNo(), remark);
        } else if ("SELL".equals(order.getSide()) && order.getFrozenQty() != null && order.getFrozenQty() > 0) {
            ExchangePositionDO pos = positionMapper.selectForUpdate(
                    order.getCustomerId(), order.getShareholderId(), order.getExchange(), order.getSecurityCode());
            if (pos != null) {
                long release = Math.min(order.getFrozenQty(), pos.getFrozenSellQty() != null ? pos.getFrozenSellQty() : 0L);
                positionMapper.update(null, new LambdaUpdateWrapper<ExchangePositionDO>()
                        .eq(ExchangePositionDO::getId, pos.getId())
                        .set(ExchangePositionDO::getAvailableQty, (pos.getAvailableQty() != null ? pos.getAvailableQty() : 0L) + release)
                        .set(ExchangePositionDO::getFrozenSellQty, (pos.getFrozenSellQty() != null ? pos.getFrozenSellQty() : 0L) - release)
                        .set(ExchangePositionDO::getUpdater, operator));
            }
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public ExchangeCorporateActionDO saveCorporateActionAtomically(ExchangeCorporateActionDO ca) {
        corporateActionMapper.insert(ca);
        return ca;
    }

    /**
     * 执行公司行动（XD/XR 除权除息参考价重算 + 差异化红利个税 + 派息/送转/配股原子落库）。
     */
    @Transactional(rollbackFor = Exception.class)
    public ExchangeCorporateActionDO executeCorporateActionAtomically(Long actionId, String operator) {
        ExchangeCorporateActionDO ca = corporateActionMapper.selectById(actionId);
        if (ca == null) {
            throw ErrorCodeConstants.CORPORATE_ACTION_NOT_EXISTS.exception();
        }
        int guard = corporateActionMapper.update(null, new LambdaUpdateWrapper<ExchangeCorporateActionDO>()
                .eq(ExchangeCorporateActionDO::getId, actionId)
                .eq(ExchangeCorporateActionDO::getStatus, "DRAFT")
                .set(ExchangeCorporateActionDO::getStatus, "EXECUTED")
                .set(ExchangeCorporateActionDO::getUpdater, operator));
        if (guard == 0) {
            throw ErrorCodeConstants.CORPORATE_ACTION_ALREADY_EXECUTED.exception();
        }

        BigDecimal cashPerShare = (ca.getCashDivPer10() != null ? ca.getCashDivPer10() : BigDecimal.ZERO)
                .divide(BigDecimal.TEN, 6, RoundingMode.HALF_UP);
        BigDecimal bonusPerShare = (ca.getBonusRatioPer10() != null ? ca.getBonusRatioPer10() : BigDecimal.ZERO)
                .divide(BigDecimal.TEN, 6, RoundingMode.HALF_UP);
        BigDecimal rightsPerShare = (ca.getRightsRatioPer10() != null ? ca.getRightsRatioPer10() : BigDecimal.ZERO)
                .divide(BigDecimal.TEN, 6, RoundingMode.HALF_UP);
        BigDecimal rightsPrice = ca.getRightsPrice() != null ? ca.getRightsPrice() : BigDecimal.ZERO;

        // 1. 除权除息理论参考价更新到证券主数据 prev_close
        ExchangeSecurityDO sec = securityMapper.selectOne(new LambdaQueryWrapper<ExchangeSecurityDO>()
                .eq(ExchangeSecurityDO::getExchange, ca.getExchange())
                .eq(ExchangeSecurityDO::getSecurityCode, ca.getSecurityCode())
                .last("LIMIT 1"));
        if (sec != null && sec.getPrevClose() != null) {
            BigDecimal denom = BigDecimal.ONE.add(bonusPerShare).add(rightsPerShare);
            BigDecimal numer = sec.getPrevClose().subtract(cashPerShare).add(rightsPrice.multiply(rightsPerShare));
            BigDecimal exRef = numer.divide(denom, 4, RoundingMode.HALF_UP).max(new BigDecimal("0.0100"));
            securityMapper.update(null, new LambdaUpdateWrapper<ExchangeSecurityDO>()
                    .eq(ExchangeSecurityDO::getId, sec.getId())
                    .set(ExchangeSecurityDO::getPrevClose, exRef)
                    .set(ExchangeSecurityDO::getUpdater, operator));
        }

        BigDecimal taxRate = switch (ca.getHoldingDaysBucket() != null ? ca.getHoldingDaysBucket() : "1M_1Y") {
            case "LT_1M" -> new BigDecimal("0.20");
            case "GT_1Y" -> BigDecimal.ZERO;
            default -> new BigDecimal("0.10");
        };

        List<ExchangePositionDO> positions = positionMapper.selectList(new LambdaQueryWrapper<ExchangePositionDO>()
                .eq(ExchangePositionDO::getExchange, ca.getExchange())
                .eq(ExchangePositionDO::getSecurityCode, ca.getSecurityCode())
                .gt(ExchangePositionDO::getTotalQty, 0L));

        long totalCashFen = 0L;
        long totalTaxFen = 0L;
        long totalSharesAdded = 0L;
        int affected = 0;

        for (ExchangePositionDO item : positions) {
            ExchangePositionDO pos = positionMapper.selectForUpdate(
                    item.getCustomerId(), item.getShareholderId(), item.getExchange(), item.getSecurityCode());
            if (pos == null || pos.getTotalQty() == null || pos.getTotalQty() <= 0) {
                continue;
            }
            affected++;
            long qty = pos.getTotalQty();

            if (cashPerShare.compareTo(BigDecimal.ZERO) > 0) {
                long grossFen = MoneyUtil.toFen(cashPerShare.multiply(BigDecimal.valueOf(qty)));
                long taxFen = MoneyUtil.toFen(MoneyUtil.toYuan(grossFen).multiply(taxRate));
                long netFen = Math.max(0L, grossFen - taxFen);
                totalCashFen += grossFen;
                totalTaxFen += taxFen;
                if (netFen > 0) {
                    customerFundAccountService.creditInflow(
                            pos.getCustomerId(), null, "EX_DIV", netFen,
                            ca.getActionNo(), ca.getActionNo() + "-" + pos.getId(), "场内除息派现(已扣红利税)");
                }
            }

            long addShares = 0L;
            if (bonusPerShare.compareTo(BigDecimal.ZERO) > 0) {
                addShares += bonusPerShare.multiply(BigDecimal.valueOf(qty)).longValue();
            }
            if (rightsPerShare.compareTo(BigDecimal.ZERO) > 0) {
                long rShares = rightsPerShare.multiply(BigDecimal.valueOf(qty)).longValue();
                if (rShares > 0 && rightsPrice.compareTo(BigDecimal.ZERO) > 0) {
                    long payFen = MoneyUtil.toFen(rightsPrice.multiply(BigDecimal.valueOf(rShares)));
                    Long accId = customerFundAccountService.freezeForPurchase(
                            pos.getCustomerId(), null, payFen, ca.getActionNo());
                    customerFundAccountService.deductFrozenForPurchase(
                            accId, payFen, ca.getActionNo(), ca.getActionNo() + "-RIGHTS");
                    totalCashFen += payFen;
                    addShares += rShares;
                }
            }

            if (addShares > 0) {
                totalSharesAdded += addShares;
                long newTotal = qty + addShares;
                long nextAvail = (pos.getAvailableQty() != null ? pos.getAvailableQty() : 0L) + addShares;
                BigDecimal oldCostAmt = (pos.getAvgCost() != null ? pos.getAvgCost() : BigDecimal.ZERO)
                        .multiply(BigDecimal.valueOf(qty));
                BigDecimal rightsAmt = rightsPrice.multiply(BigDecimal.valueOf(
                        rightsPerShare.multiply(BigDecimal.valueOf(qty)).longValue()));
                BigDecimal nextAvg = oldCostAmt.add(rightsAmt).divide(BigDecimal.valueOf(newTotal), 4, RoundingMode.HALF_UP);
                positionMapper.update(null, new LambdaUpdateWrapper<ExchangePositionDO>()
                        .eq(ExchangePositionDO::getId, pos.getId())
                        .set(ExchangePositionDO::getTotalQty, newTotal)
                        .set(ExchangePositionDO::getAvailableQty, nextAvail)
                        .set(ExchangePositionDO::getAvgCost, nextAvg)
                        .set(ExchangePositionDO::getUpdater, operator));
            }
        }

        corporateActionMapper.update(null, new LambdaUpdateWrapper<ExchangeCorporateActionDO>()
                .eq(ExchangeCorporateActionDO::getId, actionId)
                .set(ExchangeCorporateActionDO::getTotalCashFen, totalCashFen)
                .set(ExchangeCorporateActionDO::getTotalTaxFen, totalTaxFen)
                .set(ExchangeCorporateActionDO::getTotalSharesAdded, totalSharesAdded)
                .set(ExchangeCorporateActionDO::getAffectedPositions, affected)
                .set(ExchangeCorporateActionDO::getUpdater, operator));

        ca.setStatus("EXECUTED");
        ca.setTotalCashFen(totalCashFen);
        ca.setTotalTaxFen(totalTaxFen);
        ca.setTotalSharesAdded(totalSharesAdded);
        ca.setAffectedPositions(affected);
        return ca;
    }

    @Transactional(rollbackFor = Exception.class)
    public ExchangeEtfPcfDO saveEtfPcfAtomically(ExchangeEtfPcfDO pcf) {
        ExchangeEtfPcfDO existed = etfPcfMapper.selectOne(new LambdaQueryWrapper<ExchangeEtfPcfDO>()
                .eq(ExchangeEtfPcfDO::getTradeDate, pcf.getTradeDate())
                .eq(ExchangeEtfPcfDO::getExchange, pcf.getExchange())
                .eq(ExchangeEtfPcfDO::getEtfCode, pcf.getEtfCode())
                .last("LIMIT 1"));
        if (existed == null) {
            etfPcfMapper.insert(pcf);
            return pcf;
        }
        pcf.setId(existed.getId());
        pcf.setPcfNo(existed.getPcfNo());
        etfPcfMapper.updateById(pcf);
        return pcf;
    }

    /**
     * ETF 一级市场实物申赎与可转债特色业务原子执行。
     */
    @Transactional(rollbackFor = Exception.class)
    public ExchangeSpecialOrderDO executeSpecialOrderAtomically(
            ExchangeSpecialOrderDO order, BigDecimal refPrice, String operator) {
        String cat = order.getBizCategory();
        if ("ETF_CREATE".equals(cat)) {
            if (order.getCashDiffFen() != null && order.getCashDiffFen() > 0) {
                Long accId = customerFundAccountService.freezeForPurchase(
                        order.getCustomerId(), order.getFundAccountId(), order.getCashDiffFen(), order.getBizNo());
                customerFundAccountService.deductFrozenForPurchase(accId, order.getCashDiffFen(), order.getBizNo(), order.getBizNo());
                order.setFundAccountId(accId);
            } else if (order.getCashDiffFen() != null && order.getCashDiffFen() < 0) {
                customerFundAccountService.creditInflow(
                        order.getCustomerId(), order.getFundAccountId(), "ETF_CASH_REFUND",
                        Math.abs(order.getCashDiffFen()), order.getBizNo(), order.getBizNo(), "ETF实物申购现金替代退补款");
            }
            addPositionShares(order.getCustomerId(), order.getShareholderId(), order.getExchange(),
                    order.getSecurityCode(), order.getTargetQty(), refPrice, operator);
        } else if ("ETF_REDEEM".equals(cat)) {
            deductPositionShares(order.getCustomerId(), order.getShareholderId(), order.getExchange(),
                    order.getSecurityCode(), order.getTargetQty(), operator);
            if (order.getCashDiffFen() != null && order.getCashDiffFen() > 0) {
                customerFundAccountService.creditInflow(
                        order.getCustomerId(), order.getFundAccountId(), "ETF_REDEEM_CASH",
                        order.getCashDiffFen(), order.getBizNo(), order.getBizNo(), "ETF实物赎回现金差额入账");
            } else if (order.getCashDiffFen() != null && order.getCashDiffFen() < 0) {
                long payFen = Math.abs(order.getCashDiffFen());
                Long accId = customerFundAccountService.freezeForPurchase(
                        order.getCustomerId(), order.getFundAccountId(), payFen, order.getBizNo());
                customerFundAccountService.deductFrozenForPurchase(accId, payFen, order.getBizNo(), order.getBizNo());
                order.setFundAccountId(accId);
            }
        } else if ("CBOND_CONVERT".equals(cat)) {
            deductPositionShares(order.getCustomerId(), order.getShareholderId(), order.getExchange(),
                    order.getSecurityCode(), order.getApplyQty(), operator);
            addPositionShares(order.getCustomerId(), order.getShareholderId(), order.getExchange(),
                    order.getTargetCode(), order.getTargetQty(), order.getConvertPrice(), operator);
            if (order.getCashDiffFen() != null && order.getCashDiffFen() > 0) {
                customerFundAccountService.creditInflow(
                        order.getCustomerId(), order.getFundAccountId(), "CBOND_FRAC",
                        order.getCashDiffFen(), order.getBizNo(), order.getBizNo(), "可转债转股零碎尾差现金退回");
            }
        } else if ("CBOND_PUTBACK".equals(cat) || "CBOND_MATURITY".equals(cat)) {
            deductPositionShares(order.getCustomerId(), order.getShareholderId(), order.getExchange(),
                    order.getSecurityCode(), order.getApplyQty(), operator);
            if (order.getCashDiffFen() != null && order.getCashDiffFen() > 0) {
                customerFundAccountService.creditInflow(
                        order.getCustomerId(), order.getFundAccountId(), cat,
                        order.getCashDiffFen(), order.getBizNo(), order.getBizNo(), "可转债回售/到期兑付本息入账");
            }
        }
        specialOrderMapper.insert(order);
        return order;
    }

    private void addPositionShares(
            Long customerId, Long shareholderId, String exchange, String securityCode,
            long qty, BigDecimal unitCost, String operator) {
        if (qty <= 0) {
            return;
        }
        ExchangePositionDO pos = positionMapper.selectForUpdate(customerId, shareholderId, exchange, securityCode);
        if (pos == null) {
            ExchangePositionDO created = new ExchangePositionDO();
            created.setCustomerId(customerId);
            created.setShareholderId(shareholderId);
            created.setExchange(exchange);
            created.setSecurityCode(securityCode);
            created.setTotalQty(qty);
            created.setAvailableQty(qty);
            created.setTodayBoughtQty(0L);
            created.setFrozenSellQty(0L);
            created.setAvgCost(unitCost != null ? unitCost : BigDecimal.ZERO);
            created.setCostMethod("WEIGHTED_AVG");
            created.setRealizedPnlFen(0L);
            created.setTotalFeeFen(0L);
            created.setOrgCode("HQ");
            created.setBookCode("BOOK-HQ");
            created.setCreator(operator);
            created.setUpdater(operator);
            positionMapper.insert(created);
        } else {
            long oldTotal = pos.getTotalQty() != null ? pos.getTotalQty() : 0L;
            long newTotal = oldTotal + qty;
            BigDecimal oldAmt = (pos.getAvgCost() != null ? pos.getAvgCost() : BigDecimal.ZERO).multiply(BigDecimal.valueOf(oldTotal));
            BigDecimal addAmt = (unitCost != null ? unitCost : BigDecimal.ZERO).multiply(BigDecimal.valueOf(qty));
            BigDecimal nextAvg = newTotal > 0 ? oldAmt.add(addAmt).divide(BigDecimal.valueOf(newTotal), 4, RoundingMode.HALF_UP) : BigDecimal.ZERO;
            positionMapper.update(null, new LambdaUpdateWrapper<ExchangePositionDO>()
                    .eq(ExchangePositionDO::getId, pos.getId())
                    .set(ExchangePositionDO::getTotalQty, newTotal)
                    .set(ExchangePositionDO::getAvailableQty, (pos.getAvailableQty() != null ? pos.getAvailableQty() : 0L) + qty)
                    .set(ExchangePositionDO::getAvgCost, nextAvg)
                    .set(ExchangePositionDO::getUpdater, operator));
        }
    }

    private void deductPositionShares(
            Long customerId, Long shareholderId, String exchange, String securityCode, long qty, String operator) {
        ExchangePositionDO pos = positionMapper.selectForUpdate(customerId, shareholderId, exchange, securityCode);
        if (pos == null || pos.getAvailableQty() == null || pos.getAvailableQty() < qty) {
            throw ErrorCodeConstants.POSITION_INSUFFICIENT.exception();
        }
        long nextAvail = pos.getAvailableQty() - qty;
        long nextTotal = Math.max(0L, (pos.getTotalQty() != null ? pos.getTotalQty() : 0L) - qty);
        positionMapper.update(null, new LambdaUpdateWrapper<ExchangePositionDO>()
                .eq(ExchangePositionDO::getId, pos.getId())
                .set(ExchangePositionDO::getAvailableQty, nextAvail)
                .set(ExchangePositionDO::getTotalQty, nextTotal)
                .set(ExchangePositionDO::getUpdater, operator));
    }
}
