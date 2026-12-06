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
 * 新浪财经开放式基金历史净值行情源。
 *
 * <p>接口：{@code GET https://stock.finance.sina.com.cn/fundInfo/api/openapi.php/CaihuiFundInfoService.getNav?symbol={code}&page=1&num={pageSize}}
 * 主要覆盖非货币公募基金（fbrq/jjjz/ljjz）；货币基金返回空列表时由组合器自动切换至东财/蛋卷渠道。
 */
@Slf4j
@Component
public class SinaNavSource extends AbstractNavChannel {

    public static final String CHANNEL_CODE = "sina";

    public SinaNavSource(SamNavProperties props, TradeCalendarService tradeCalendarService) {
        super(props, tradeCalendarService);
    }

    @Override
    public String name() {
        return CHANNEL_CODE;
    }

    @Override
    public String displayName() {
        return "新浪财经（开放式基金 OpenAPI）";
    }

    @Override
    public boolean isEnabled() {
        return props.getSina() != null && props.getSina().isEnabled()
                && StringUtils.hasText(props.getSina().getBaseUrl());
    }

    @Override
    public String endpoint() {
        return props.getSina() != null ? props.getSina().getBaseUrl() : "";
    }

    @Override
    public FetchOutcome fetchOutcome(ProductDO product, LocalDate lastNavDate) {
        if (!isEnabled()) {
            return FetchOutcome.fail("渠道已禁用");
        }
        if (isMoneyFund(product)) {
            // 新浪 getNav 不返回货币基金万份收益，明确标记未命中以便多渠道无缝降级至东财/蛋卷
            return FetchOutcome.ok(false, List.of());
        }
        String code = normalizeFundCode(product);
        if (!StringUtils.hasText(code)) {
            return FetchOutcome.fail("产品代码为空");
        }
        try {
            var cfg = props.getSina();
            int size = Math.max(1, Math.min(cfg.getPageSize(), 100));
            String url = cfg.getBaseUrl() + "?symbol=" + URLEncoder.encode(code, StandardCharsets.UTF_8)
                    + "&page=1&num=" + size;
            String body = httpGet(url, cfg.getReferer());
            JsonNode root = readJson(body);
            JsonNode list = root.path("result").path("data").path("data");
            if (!list.isArray() || list.isEmpty()) {
                return FetchOutcome.ok(false, List.of());
            }
            List<NavPoint> parsed = new ArrayList<>(list.size());
            for (JsonNode row : list) {
                LocalDate navDate = parseDatePrefix(jsonText(row, "fbrq"));
                BigDecimal jjjz = parseDec(jsonText(row, "jjjz"));
                BigDecimal ljjz = parseDec(jsonText(row, "ljjz"));
                NavPoint pt = navDate != null ? buildPoint(product, navDate, jjjz, ljjz) : null;
                if (pt != null) {
                    parsed.add(pt);
                }
            }
            if (parsed.isEmpty()) {
                return FetchOutcome.ok(false, List.of());
            }
            return FetchOutcome.ok(true, filterAndSort(parsed, lastNavDate));
        } catch (Exception ex) {
            log.debug("[sina] fetch failed for code={}: {}", code, ex.getMessage());
            return FetchOutcome.fail(ex.getMessage());
        }
    }
}
