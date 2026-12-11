package com.sam.invest.server.observability;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * SAM 业务可观测性指标与健康探针（Prometheus Gauges + /actuator/health samBusiness）。
 */
@Slf4j
@Component("samBusinessHealthIndicator")
@RequiredArgsConstructor
public class SamObservabilityMetrics implements HealthIndicator {

    private static final long SNAPSHOT_CACHE_MS = 500L;

    private final MeterRegistry meterRegistry;
    private final JdbcTemplate jdbcTemplate;

    private volatile MetricsSnapshot snapshot = new MetricsSnapshot(0L, 0L, 0L, 0L, 0L, null);

    @PostConstruct
    public void registerGauges() {
        Gauge.builder("sam.approval.pending", this, m -> m.currentSnapshot().pendingApprovals())
                .description("Pending maker-checker approval requests")
                .register(meterRegistry);
        Gauge.builder("sam.gateway.processing", this, m -> m.currentSnapshot().processingGatewayTxns())
                .description("Bank gateway transactions in PROCESSING state")
                .register(meterRegistry);
        Gauge.builder("sam.reconcile.discrepancies.open", this, m -> m.currentSnapshot().openReconcileDiscrepancies())
                .description("Unresolved bank statement reconciliation discrepancies")
                .register(meterRegistry);
        Gauge.builder("sam.trade.orders.active", this, m -> m.currentSnapshot().activeTradeOrders())
                .description("Active non-terminal trade orders")
                .register(meterRegistry);
    }

    @Override
    public Health health() {
        MetricsSnapshot snap = refreshNow();
        if (snap.error() != null) {
            return Health.down()
                    .withDetail("error", snap.error())
                    .build();
        }
        return Health.up()
                .withDetail("pendingApprovals", snap.pendingApprovals())
                .withDetail("processingGatewayTxns", snap.processingGatewayTxns())
                .withDetail("openReconcileDiscrepancies", snap.openReconcileDiscrepancies())
                .withDetail("activeTradeOrders", snap.activeTradeOrders())
                .build();
    }

    private MetricsSnapshot currentSnapshot() {
        MetricsSnapshot cur = snapshot;
        if (System.currentTimeMillis() - cur.refreshedAtMs() <= SNAPSHOT_CACHE_MS) {
            return cur;
        }
        return refreshNow();
    }

    private synchronized MetricsSnapshot refreshNow() {
        long now = System.currentTimeMillis();
        MetricsSnapshot cur = snapshot;
        if (now - cur.refreshedAtMs() <= SNAPSHOT_CACHE_MS && cur.error() == null) {
            return cur;
        }
        try {
            long pendingApprovals = countSql(
                    "SELECT COUNT(*) FROM approval_request WHERE status = 'PENDING' AND deleted = 0");
            long processingGateway = countSql(
                    "SELECT COUNT(*) FROM bank_gateway_txn WHERE status = 'PROCESSING' AND deleted = 0");
            long openReconcile = countSql(
                    "SELECT COUNT(*) FROM bank_statement_reconcile WHERE match_status <> 'MATCHED' AND resolved = 0 AND deleted = 0");
            long activeOrders = countSql(
                    "SELECT COUNT(*) FROM trade_order WHERE status NOT IN ('COMPLETED', 'CANCELLED') AND deleted = 0");
            MetricsSnapshot next = new MetricsSnapshot(
                    pendingApprovals, processingGateway, openReconcile, activeOrders, now, null);
            snapshot = next;
            return next;
        } catch (Exception ex) {
            log.warn("[observability] refresh business metrics failed: {}", ex.getMessage());
            MetricsSnapshot err = new MetricsSnapshot(
                    cur.pendingApprovals(), cur.processingGatewayTxns(),
                    cur.openReconcileDiscrepancies(), cur.activeTradeOrders(), now, ex.getMessage());
            snapshot = err;
            return err;
        }
    }

    private long countSql(String sql) {
        Long val = jdbcTemplate.queryForObject(sql, Long.class);
        return val != null ? val : 0L;
    }

    private record MetricsSnapshot(
            long pendingApprovals,
            long processingGatewayTxns,
            long openReconcileDiscrepancies,
            long activeTradeOrders,
            long refreshedAtMs,
            String error) {
    }
}
