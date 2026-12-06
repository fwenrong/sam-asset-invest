package com.sam.invest.product.nav;

import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.system.service.TradeCalendarService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 蛋卷基金（雪球公开净值行情源）。
 *
 * <p>接口：{@code GET https://danjuanfunds.com/djapi/fund/nav/history/{code}?size={pageSize}&page=1}
 * 返回 {@code data.items[]}：非货币基金 {@code nav}=单位净值，{@code value}=复权/参考净值；货币基金 {@code nav}=万份收益，{@code value}=七日年化(%)。
 */
@Slf4j
@Component
public class DanjuanNavSource extends AbstractNavChannel {

    public static final String CHANNEL_CODE = "danjuan";

    public DanjuanNavSource(SamNavProperties props, TradeCalendarService tradeCalendarService) {
        super(props, tradeCalendarService);
    }

    @Override
    public String name() {
        return CHANNEL_CODE;
    }

    @Override
    public String displayName() {
        return "蛋卷基金（雪球公开净值接口）";
    }

    @Override
    public boolean isEnabled() {
        return props.getDanjuan() != null && props.getDanjuan().isEnabled()
                && StringUtils.hasText(props.getDanjuan().getBaseUrl());
    }

    @Override
    public String endpoint() {
        return props.getDanjuan() != null ? props.getDanjuan().getBaseUrl() : "";
    }

    @Override
    public FetchOutcome fetchOutcome(ProductDO product, LocalDate lastNavDate) {
        if (!isEnabled()) {
            return FetchOutcome.fail("渠道已禁用");
        }
        String code = normalizeFundCode(product);
        if (!StringUtils.hasText(code)) {
            return FetchOutcome.fail("产品代码为空");
        }
        try {
            var cfg = props.getDanjuan();
            int size = Math.max(1, Math.min(cfg.getPageSize(), 100));
            String base = cfg.getBaseUrl().endsWith("/") ? cfg.getBaseUrl().substring(0, cfg.getBaseUrl().length() - 1) : cfg.getBaseUrl();
            String url = base + "/" + URLEncoder.encode(code, StandardCharsets.UTF_8) + "?size=" + size + "&page=1";
            String body = httpGet(url, cfg.getReferer());
            JsonNode root = readJson(body);
            JsonNode items = root.path("data").path("items");
            if (!items.isArray() || items.isEmpty()) {
                return FetchOutcome.ok(false, List.of());
            }
            List<NavPoint> parsed = new ArrayList<>(items.size());
            for (JsonNode row : items) {
                LocalDate navDate = parseDatePrefix(jsonText(row, "date"));
                BigDecimal primary = parseDec(jsonText(row, "nav"));
                BigDecimal secondary = parseDec(jsonText(row, "value"));
                NavPoint pt = navDate != null ? buildPoint(product, navDate, primary, secondary) : null;
                if (pt != null) {
                    parsed.add(pt);
                }
            }
            if (parsed.isEmpty()) {
                return FetchOutcome.ok(false, List.of());
            }
            return FetchOutcome.ok(true, filterAndSort(parsed, lastNavDate));
        } catch (Exception ex) {
            log.debug("[danjuan] fetch failed for code={}: {}", code, ex.getMessage());
            return FetchOutcome.fail(ex.getMessage());
        }
    }
}
