package com.sam.invest.exchange.broker;

import com.sam.invest.exchange.dal.dataobject.ExchangeOrderDO;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 券商/交易所报盘通道抽象（适配柜台 API / FIX / STEP / 二进制协议）。
 */
public interface BrokerOrderGateway {

    record GatewayStatus(
            String channelCode,
            String state,
            boolean connected,
            LocalDateTime lastHeartbeatTime,
            long sentCount,
            long reconnectCount
    ) {
    }

    record SubmitResult(
            boolean accepted,
            String brokerChannel,
            String brokerOrderId,
            String rejectReason,
            LocalDateTime sentTime
    ) {
    }

    record CancelResult(
            boolean accepted,
            String rejectReason
    ) {
    }

    record SyncItem(
            String orderNo,
            String brokerOrderId,
            String execId,
            String execType,
            BigDecimal execPrice,
            Long execQty,
            LocalDateTime execTime,
            String reason
    ) {
    }

    String getChannelCode();

    GatewayStatus getStatus();

    void disconnect();

    GatewayStatus reconnect();

    SubmitResult submitOrder(ExchangeOrderDO order);

    CancelResult cancelOrder(ExchangeOrderDO order);

    List<SyncItem> syncOpenOrders(List<ExchangeOrderDO> openOrders);
}
