package com.sam.invest.exchange.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.exchange.broker.BrokerOrderGateway;
import com.sam.invest.exchange.controller.vo.ExchangeExecutionReportReqVO;
import com.sam.invest.exchange.dal.dataobject.ExchangeExecutionDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeOrderDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeSecurityDO;
import com.sam.invest.exchange.dal.mysql.ExchangeExecutionMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeOrderMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeSecurityMapper;
import com.sam.invest.exchange.enums.ErrorCodeConstants;
import com.sam.invest.exchange.service.manager.ExchangeManager;
import com.sam.invest.system.util.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ExchangeExecutionServiceImpl implements ExchangeExecutionService {

    private final BrokerOrderGateway brokerOrderGateway;
    private final ExchangeOrderMapper orderMapper;
    private final ExchangeExecutionMapper executionMapper;
    private final ExchangeSecurityMapper securityMapper;
    private final ExchangeManager exchangeManager;

    @Override
    public BrokerOrderGateway.GatewayStatus getGatewayStatus() {
        return brokerOrderGateway.getStatus();
    }

    @Override
    public BrokerOrderGateway.GatewayStatus disconnectGateway() {
        brokerOrderGateway.disconnect();
        return brokerOrderGateway.getStatus();
    }

    @Override
    public BrokerOrderGateway.GatewayStatus reconnectAndSync() {
        BrokerOrderGateway.GatewayStatus status = brokerOrderGateway.reconnect();
        syncOpenOrders();
        return status;
    }

    @Override
    public int syncOpenOrders() {
        List<ExchangeOrderDO> openOrders = orderMapper.selectList(new LambdaQueryWrapper<ExchangeOrderDO>()
                .in(ExchangeOrderDO::getStatus, "PENDING_NEW", "NEW", "PART_FILLED")
                .orderByAsc(ExchangeOrderDO::getId));
        if (openOrders.isEmpty()) {
            return 0;
        }
        String operator = SecurityUtils.getUsernameOrSystem();
        List<BrokerOrderGateway.SyncItem> items = brokerOrderGateway.syncOpenOrders(openOrders);
        int synced = 0;
        for (BrokerOrderGateway.SyncItem item : items) {
            ExchangeOrderDO order = orderMapper.selectOne(new LambdaQueryWrapper<ExchangeOrderDO>()
                    .eq(ExchangeOrderDO::getOrderNo, item.orderNo())
                    .last("LIMIT 1"));
            if (order == null) {
                continue;
            }
            if ("ACK".equals(item.execType())) {
                exchangeManager.markOrderBrokerAckAtomically(
                        order.getId(), brokerOrderGateway.getChannelCode(), item.brokerOrderId(),
                        item.execTime() != null ? item.execTime() : LocalDateTime.now(), operator);
                synced++;
            } else if ("TRADE".equals(item.execType()) || "CANCELED".equals(item.execType()) || "REJECTED".equals(item.execType())) {
                ExchangeExecutionReportReqVO req = new ExchangeExecutionReportReqVO();
                req.setOrderId(order.getId());
                req.setOrderNo(order.getOrderNo());
                req.setBrokerOrderId(item.brokerOrderId());
                req.setExecId(item.execId());
                req.setExecType(item.execType());
                req.setExecPrice(item.execPrice());
                req.setExecQty(item.execQty());
                req.setExecTime(item.execTime());
                req.setReason(item.reason());
                onExecutionReport(req);
                synced++;
            }
        }
        return synced;
    }

    @Override
    public ExchangeExecutionDO onExecutionReport(ExchangeExecutionReportReqVO reqVO) {
        ExchangeOrderDO order = null;
        if (reqVO.getOrderId() != null) {
            order = orderMapper.selectById(reqVO.getOrderId());
        }
        if (order == null && StringUtils.hasText(reqVO.getOrderNo())) {
            order = orderMapper.selectOne(new LambdaQueryWrapper<ExchangeOrderDO>()
                    .eq(ExchangeOrderDO::getOrderNo, reqVO.getOrderNo().trim())
                    .last("LIMIT 1"));
        }
        if (order == null && StringUtils.hasText(reqVO.getBrokerOrderId())) {
            order = orderMapper.selectOne(new LambdaQueryWrapper<ExchangeOrderDO>()
                    .eq(ExchangeOrderDO::getBrokerOrderId, reqVO.getBrokerOrderId().trim())
                    .last("LIMIT 1"));
        }
        if (order == null) {
            throw ErrorCodeConstants.ORDER_NOT_EXISTS.exception();
        }
        boolean tPlusZero = false;
        String securityType = "STOCK";
        if (order.getSecurityId() != null) {
            ExchangeSecurityDO sec = securityMapper.selectById(order.getSecurityId());
            if (sec != null) {
                tPlusZero = Objects.equals(sec.getSettlementCycle(), 0);
                if (StringUtils.hasText(sec.getSecurityType())) {
                    securityType = sec.getSecurityType();
                }
            }
        }
        return exchangeManager.applyExecutionAtomically(
                order.getId(), reqVO, tPlusZero, securityType, SecurityUtils.getUsernameOrSystem());
    }

    @Override
    public ExchangeExecutionDO simulateFill(Long orderId, Long execQty, BigDecimal execPrice) {
        ExchangeOrderDO order = orderMapper.selectById(orderId);
        if (order == null) {
            throw ErrorCodeConstants.ORDER_NOT_EXISTS.exception();
        }
        long remaining = (order.getQty() != null ? order.getQty() : 0L)
                - (order.getFilledQty() != null ? order.getFilledQty() : 0L);
        if (remaining <= 0) {
            throw ErrorCodeConstants.ORDER_STATUS_CONFLICT.exception();
        }
        long qty = (execQty != null && execQty > 0) ? Math.min(execQty, remaining) : remaining;
        BigDecimal price = (execPrice != null && execPrice.compareTo(BigDecimal.ZERO) > 0) ? execPrice : order.getPrice();
        String brokerOrderId = StringUtils.hasText(order.getBrokerOrderId())
                ? order.getBrokerOrderId()
                : ("BRK-" + order.getOrderNo());

        ExchangeExecutionReportReqVO req = new ExchangeExecutionReportReqVO();
        req.setOrderId(order.getId());
        req.setOrderNo(order.getOrderNo());
        req.setBrokerOrderId(brokerOrderId);
        req.setExecId("EXEC-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase());
        req.setExecType("TRADE");
        req.setExecPrice(price);
        req.setExecQty(qty);
        req.setExecTime(LocalDateTime.now());
        req.setRawPayload("{\"sim\":true}");
        return onExecutionReport(req);
    }

    @Override
    public PageResult<ExchangeExecutionDO> getExecutionPage(String exchange, String keyword, int pageNo, int pageSize) {
        String normEx = StringUtils.hasText(exchange) ? exchange.trim().toUpperCase() : null;
        String kw = StringUtils.hasText(keyword) ? keyword.trim() : null;
        Page<ExchangeExecutionDO> page = executionMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<ExchangeExecutionDO>()
                        .eq(StringUtils.hasText(normEx), ExchangeExecutionDO::getExchange, normEx)
                        .and(StringUtils.hasText(kw), w -> w
                                .like(ExchangeExecutionDO::getOrderNo, kw)
                                .or().like(ExchangeExecutionDO::getBrokerOrderId, kw)
                                .or().like(ExchangeExecutionDO::getExecId, kw)
                                .or().like(ExchangeExecutionDO::getSecurityCode, kw))
                        .orderByDesc(ExchangeExecutionDO::getId));
        return PageResult.from(page);
    }
}
