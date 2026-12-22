package com.sam.invest.exchange.broker;

import com.sam.invest.exchange.dal.dataobject.ExchangeOrderDO;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 模拟券商 STEP/柜台报盘通道：支持申报、撤单、断线模拟、重连及未结委托补拉同步。
 */
@Component
public class MockBrokerOrderGateway implements BrokerOrderGateway {

    public static final String CHANNEL_CODE = "MOCK_STEP";

    private final AtomicBoolean connected = new AtomicBoolean(true);
    private final AtomicLong sentCount = new AtomicLong(0);
    private final AtomicLong reconnectCount = new AtomicLong(0);
    private final AtomicLong brokerSeq = new AtomicLong(100000);
    private volatile LocalDateTime lastHeartbeatTime = LocalDateTime.now();

    /** 已受理的券商委托映射：orderNo -> brokerOrderId */
    private final Map<String, String> acceptedOrders = new ConcurrentHashMap<>();

    @Override
    public String getChannelCode() {
        return CHANNEL_CODE;
    }

    @Override
    public GatewayStatus getStatus() {
        boolean isUp = connected.get();
        return new GatewayStatus(
                CHANNEL_CODE,
                isUp ? "CONNECTED" : "DISCONNECTED",
                isUp,
                lastHeartbeatTime,
                sentCount.get(),
                reconnectCount.get()
        );
    }

    @Override
    public void disconnect() {
        connected.set(false);
    }

    @Override
    public GatewayStatus reconnect() {
        connected.set(true);
        reconnectCount.incrementAndGet();
        lastHeartbeatTime = LocalDateTime.now();
        return getStatus();
    }

    @Override
    public SubmitResult submitOrder(ExchangeOrderDO order) {
        if (!connected.get()) {
            return new SubmitResult(false, CHANNEL_CODE, null, "GATEWAY_DISCONNECTED", LocalDateTime.now());
        }
        lastHeartbeatTime = LocalDateTime.now();
        sentCount.incrementAndGet();
        String brokerOrderId = acceptedOrders.computeIfAbsent(
                order.getOrderNo(),
                k -> "BRK" + brokerSeq.incrementAndGet()
        );
        return new SubmitResult(true, CHANNEL_CODE, brokerOrderId, null, LocalDateTime.now());
    }

    @Override
    public CancelResult cancelOrder(ExchangeOrderDO order) {
        if (!connected.get()) {
            return new CancelResult(false, "报盘通道已断线，撤单暂未送达");
        }
        lastHeartbeatTime = LocalDateTime.now();
        return new CancelResult(true, null);
    }

    @Override
    public List<SyncItem> syncOpenOrders(List<ExchangeOrderDO> openOrders) {
        List<SyncItem> items = new ArrayList<>();
        if (!connected.get() || openOrders == null) {
            return items;
        }
        lastHeartbeatTime = LocalDateTime.now();
        for (ExchangeOrderDO order : openOrders) {
            if ("PENDING_NEW".equals(order.getStatus())) {
                String brokerOrderId = acceptedOrders.computeIfAbsent(
                        order.getOrderNo(),
                        k -> "BRK" + brokerSeq.incrementAndGet()
                );
                items.add(new SyncItem(
                        order.getOrderNo(),
                        brokerOrderId,
                        null,
                        "ACK",
                        null,
                        0L,
                        LocalDateTime.now(),
                        null
                ));
            }
        }
        return items;
    }
}
