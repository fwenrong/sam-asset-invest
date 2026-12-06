package com.sam.invest.product.nav;

import com.sam.invest.product.dal.dataobject.ProductDO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 可配置多渠道净值路由与主备降级聚合器（默认注入的 {@link NavSource} 主实现）。
 *
 * <p>特性：
 * <ul>
 *   <li>多渠道优先级：按 {@code sam.nav.channels} 顺序依次调用已启用外部渠道（eastmoney → danjuan → sina → valuation-file）；</li>
 *   <li>健康状态与快速熔断：单渠道连续失败达到阈值（3 次）时自动熔断 60 秒，批量同步期间秒级切至备用渠道；</li>
 *   <li>演示隔离：{@code 9xxxxx} 虚构演示代码在开启 {@code fallbackToMock} 时直达估值表/mock，真实公募代码全量走外部行情接口。</li>
 * </ul>
 */
@Slf4j
@Primary
@Component
public class CompositeNavSource implements NavSource {

    private static final Set<String> PUBLIC_MARKET_CHANNELS = Set.of(
            EastmoneyNavSource.CHANNEL_CODE, DanjuanNavSource.CHANNEL_CODE, SinaNavSource.CHANNEL_CODE);
    private static final int CIRCUIT_BREAKER_THRESHOLD = 3;
    private static final long CIRCUIT_BREAKER_OPEN_SECONDS = 60L;

    private final SamNavProperties props;
    private final Map<String, NavChannel> channelMap;
    private final Map<String, ChannelHealth> healthMap = new ConcurrentHashMap<>();

    public CompositeNavSource(SamNavProperties props, List<NavChannel> channels) {
        this.props = props;
        this.channelMap = channels.stream()
                .collect(Collectors.toMap(c -> c.name().toLowerCase(), Function.identity(), (a, b) -> a, LinkedHashMap::new));
    }

    @Override
    public String name() {
        return props.getProvider();
    }

    @Override
    public List<NavPoint> fetchAfter(ProductDO product, LocalDate lastNavDate) {
        return fetchWithTrace(product, lastNavDate, null).points();
    }

    public TraceResult fetchWithTrace(ProductDO product, LocalDate lastNavDate, String overrideChannel) {
        boolean explicitOverride = StringUtils.hasText(overrideChannel);
        String effectiveProvider = explicitOverride
                ? overrideChannel.trim().toLowerCase()
                : (StringUtils.hasText(props.getProvider()) ? props.getProvider().trim().toLowerCase() : "composite");

        List<String> order = resolveOrder(effectiveProvider);
        List<String> tried = new ArrayList<>();
        Map<String, String> errors = new LinkedHashMap<>();

        boolean isSyntheticDemoCode = props.isSkipExternalMarketsForDemoPrefix()
                && props.isFallbackToMock()
                && "composite".equals(effectiveProvider)
                && !explicitOverride
                && product != null
                && StringUtils.hasText(product.getProductCode())
                && product.getProductCode().trim().startsWith("9");

        for (String code : order) {
            NavChannel channel = channelMap.get(code);
            if (channel == null || !channel.isEnabled()) {
                continue;
            }
            if (isSyntheticDemoCode && PUBLIC_MARKET_CHANNELS.contains(code)) {
                continue;
            }
            if (!explicitOverride && isCircuitOpen(code)) {
                errors.put(code, "熔断保护中（快速切至备源）");
                continue;
            }
            tried.add(code);
            NavChannel.FetchOutcome outcome = channel.fetchOutcome(product, lastNavDate);
            if (StringUtils.hasText(outcome.error())) {
                errors.put(code, outcome.error());
                recordFailure(code, outcome.error());
                continue;
            }
            recordSuccess(code, outcome.fundRecognized() ? "已识别" : "无该代码记录");
            if (outcome.fundRecognized()) {
                return new TraceResult(outcome.points(), code, true, tried, errors);
            }
        }

        if ("composite".equals(effectiveProvider) && props.isFallbackToMock()) {
            NavChannel mock = channelMap.get(MockNavSource.CHANNEL_CODE);
            if (mock != null && mock.isEnabled() && !tried.contains(MockNavSource.CHANNEL_CODE)) {
                tried.add(MockNavSource.CHANNEL_CODE);
                NavChannel.FetchOutcome mockOut = mock.fetchOutcome(product, lastNavDate);
                return new TraceResult(mockOut.points(), MockNavSource.CHANNEL_CODE + "(fallback)", mockOut.fundRecognized(), tried, errors);
            }
        }

        return new TraceResult(List.of(), tried.isEmpty() ? effectiveProvider : String.join(",", tried), false, tried, errors);
    }

    public List<Map<String, Object>> describeChannels() {
        List<String> priorityList = props.getChannels() != null ? props.getChannels() : List.of();
        List<Map<String, Object>> result = new ArrayList<>();
        for (NavChannel ch : channelMap.values()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("code", ch.name());
            row.put("displayName", ch.displayName());
            row.put("enabled", ch.isEnabled());
            row.put("endpoint", ch.endpoint());
            int idx = priorityList.indexOf(ch.name());
            row.put("priority", idx >= 0 ? idx + 1 : null);
            ChannelHealth h = healthMap.get(ch.name());
            row.put("lastStatus", h != null ? h.status() : "IDLE");
            row.put("lastDetail", h != null ? h.detail() : null);
            row.put("lastCheckTime", h != null ? h.checkedAt().toString() : null);
            result.add(row);
        }
        return result;
    }

    private boolean isCircuitOpen(String code) {
        ChannelHealth h = healthMap.get(code);
        return h != null && h.openUntil() != null && LocalDateTime.now().isBefore(h.openUntil());
    }

    private void recordSuccess(String code, String detail) {
        healthMap.put(code, new ChannelHealth("OK", detail, 0, null, LocalDateTime.now()));
    }

    private void recordFailure(String code, String error) {
        ChannelHealth prev = healthMap.get(code);
        int failCount = (prev != null ? prev.consecutiveFailures() : 0) + 1;
        LocalDateTime openUntil = failCount >= CIRCUIT_BREAKER_THRESHOLD
                ? LocalDateTime.now().plusSeconds(CIRCUIT_BREAKER_OPEN_SECONDS)
                : null;
        String status = openUntil != null ? "CIRCUIT_OPEN" : "ERROR";
        healthMap.put(code, new ChannelHealth(status, error, failCount, openUntil, LocalDateTime.now()));
    }

    private List<String> resolveOrder(String effectiveProvider) {
        if (!"composite".equals(effectiveProvider)) {
            return List.of(effectiveProvider);
        }
        List<String> configured = props.getChannels();
        if (configured != null && !configured.isEmpty()) {
            return configured.stream().map(String::toLowerCase).toList();
        }
        return new ArrayList<>(channelMap.keySet());
    }

    public record TraceResult(
            List<NavPoint> points,
            String usedChannel,
            boolean recognized,
            List<String> triedChannels,
            Map<String, String> channelErrors
    ) {}

    private record ChannelHealth(String status, String detail, int consecutiveFailures,
                                 LocalDateTime openUntil, LocalDateTime checkedAt) {}
}
