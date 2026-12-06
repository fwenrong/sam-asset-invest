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
 * 东方财富 / 天天基金开放式净值行情源。
 *
 * <p>接口：{@code GET https://api.fund.eastmoney.com/f10/lsjz?fundCode={code}&pageIndex=1&pageSize={pageSize}}
 * （需携带 {@code Referer: http://fundf10.eastmoney.com/}）；
 * 非货币基金 DWJZ=单位净值、LJJZ=累计净值；货币基金 DWJZ=每万份收益、LJJZ=七日年化(%)。
 */
@Slf4j
@Component
public class EastmoneyNavSource extends AbstractNavChannel {

    public static final String CHANNEL_CODE = "eastmoney";

    public EastmoneyNavSource(SamNavProperties props, TradeCalendarService tradeCalendarService) {
        super(props, tradeCalendarService);
    }

    @Override
    public String name() {
        return CHANNEL_CODE;
    }

    @Override
    public String displayName() {
        return "天天基金（东方财富 F10 历史净值）";
    }

    @Override
    public boolean isEnabled() {
        return props.getEastmoney() != null && props.getEastmoney().isEnabled()
                && StringUtils.hasText(props.getEastmoney().getBaseUrl());
    }

    @Override
    public String endpoint() {
        return props.getEastmoney() != null ? props.getEastmoney().getBaseUrl() : "";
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
            var cfg = props.getEastmoney();
            int size = Math.max(1, Math.min(cfg.getPageSize(), 100));
            String url = cfg.getBaseUrl() + "?fundCode=" + URLEncoder.encode(code, StandardCharsets.UTF_8)
                    + "&pageIndex=1&pageSize=" + size;
            String body = httpGet(url, cfg.getReferer());
            JsonNode root = readJson(body);
            JsonNode errNode = root.get("ErrCode");
            if (errNode != null && !errNode.isNull() && errNode.asInt(0) != 0) {
                String msg = jsonText(root, "ErrMsg");
                return FetchOutcome.fail("ErrCode=" + errNode.asInt() + (StringUtils.hasText(msg) ? ":" + msg : ""));
            }
            JsonNode list = root.path("Data").path("LSJZList");
            if (!list.isArray() || list.isEmpty()) {
                return FetchOutcome.ok(false, List.of());
            }
            List<NavPoint> parsed = new ArrayList<>(list.size());
            for (JsonNode row : list) {
                LocalDate navDate = parseDatePrefix(jsonText(row, "FSRQ"));
                BigDecimal dwjz = parseDec(jsonText(row, "DWJZ"));
                BigDecimal ljjz = parseDec(jsonText(row, "LJJZ"));
                NavPoint pt = navDate != null ? buildPoint(product, navDate, dwjz, ljjz) : null;
                if (pt != null) {
                    parsed.add(pt);
                }
            }
            if (parsed.isEmpty()) {
                return FetchOutcome.ok(false, List.of());
            }
            return FetchOutcome.ok(true, filterAndSort(parsed, lastNavDate));
        } catch (Exception ex) {
            log.debug("[eastmoney] fetch failed for code={}: {}", code, ex.getMessage());
            return FetchOutcome.fail(ex.getMessage());
        }
    }
}
