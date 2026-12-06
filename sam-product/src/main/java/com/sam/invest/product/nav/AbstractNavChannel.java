package com.sam.invest.product.nav;

import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.system.service.TradeCalendarService;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;

/**
 * 外部 HTTP 行情渠道共用基类：统一 HTTP/1.1 请求、JSON 解析、货币/非货币净值归一化及交易日历过滤。
 */
public abstract class AbstractNavChannel implements NavChannel {

    protected static final int PRODUCT_TYPE_MONEY = 3;
    private static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";

    protected final SamNavProperties props;
    protected final TradeCalendarService tradeCalendarService;
    protected final JsonMapper jsonMapper = JsonMapper.builder().build();

    private volatile HttpClient cachedClient;
    private volatile int cachedTimeoutSeconds = -1;

    protected AbstractNavChannel(SamNavProperties props, TradeCalendarService tradeCalendarService) {
        this.props = props;
        this.tradeCalendarService = tradeCalendarService;
    }

    protected HttpClient httpClient() {
        int sec = Math.max(2, props.getTimeoutSeconds());
        if (cachedClient == null || cachedTimeoutSeconds != sec) {
            cachedTimeoutSeconds = sec;
            HttpClient.Builder builder = HttpClient.newBuilder()
                    .version(HttpClient.Version.HTTP_1_1)
                    .connectTimeout(Duration.ofSeconds(sec))
                    .followRedirects(HttpClient.Redirect.NORMAL);
            ProxySelector proxy = resolveProxySelector();
            if (proxy != null) {
                builder.proxy(proxy);
            }
            cachedClient = builder.build();
        }
        return cachedClient;
    }

    private ProxySelector resolveProxySelector() {
        if (StringUtils.hasText(props.getProxyHost()) && props.getProxyPort() != null && props.getProxyPort() > 0) {
            return ProxySelector.of(new InetSocketAddress(props.getProxyHost().trim(), props.getProxyPort()));
        }
        if (!props.isAutoProxy()) {
            return null;
        }
        for (String envKey : List.of("HTTPS_PROXY", "https_proxy", "HTTP_PROXY", "http_proxy")) {
            String raw = System.getenv(envKey);
            if (!StringUtils.hasText(raw)) {
                continue;
            }
            try {
                URI uri = URI.create(raw.trim().contains("://") ? raw.trim() : "http://" + raw.trim());
                if (StringUtils.hasText(uri.getHost()) && uri.getPort() > 0) {
                    return ProxySelector.of(new InetSocketAddress(uri.getHost(), uri.getPort()));
                }
            } catch (Exception ignored) {
            }
        }
        return ProxySelector.getDefault();
    }

    protected String httpGet(String url, String referer) throws Exception {
        int sec = Math.max(2, props.getTimeoutSeconds());
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(sec))
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json, text/plain, */*")
                .GET();
        if (StringUtils.hasText(referer)) {
            builder.header("Referer", referer);
        }
        HttpResponse<String> resp = httpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IllegalStateException("HTTP " + resp.statusCode());
        }
        return resp.body();
    }

    protected JsonNode readJson(String body) {
        return jsonMapper.readTree(body);
    }

    @Override
    public List<NavPoint> fetchAfter(ProductDO product, LocalDate lastNavDate) {
        return fetchOutcome(product, lastNavDate).points();
    }

    /** 规范化 6 位基金代码（剔除 .OF / .SH / .SZ 等交易所后缀） */
    protected String normalizeFundCode(ProductDO product) {
        if (product == null || !StringUtils.hasText(product.getProductCode())) {
            return "";
        }
        String code = product.getProductCode().trim().toUpperCase();
        int dot = code.indexOf('.');
        if (dot > 0) {
            code = code.substring(0, dot);
        }
        return code;
    }

    protected boolean isMoneyFund(ProductDO product) {
        return product != null && Integer.valueOf(PRODUCT_TYPE_MONEY).equals(product.getType());
    }

    /** 按交易日历及增量起始日过滤并升序排序 */
    protected List<NavPoint> filterAndSort(List<NavPoint> raw, LocalDate lastNavDate) {
        LocalDate today = LocalDate.now();
        LocalDate earliestInitial = today.minusDays(Math.max(1, props.getInitialLookbackDays()));
        return raw.stream()
                .filter(p -> p.navDate() != null && !p.navDate().isAfter(today))
                .filter(p -> tradeCalendarService.isTradingDay(p.navDate()))
                .filter(p -> lastNavDate != null ? p.navDate().isAfter(lastNavDate) : !p.navDate().isBefore(earliestInitial))
                .sorted(Comparator.comparing(NavPoint::navDate))
                .toList();
    }

    /** 构造单条净值点（区分非货币与货币型：货币型净值固定 1.0000，primaryVal=万份收益、secondaryVal=七日年化） */
    protected NavPoint buildPoint(ProductDO product, LocalDate navDate, BigDecimal primaryVal, BigDecimal secondaryVal) {
        if (isMoneyFund(product)) {
            BigDecimal profit10k = primaryVal != null && primaryVal.compareTo(BigDecimal.ZERO) > 0
                    ? primaryVal.setScale(4, RoundingMode.HALF_UP) : null;
            BigDecimal ann7d = secondaryVal != null && secondaryVal.compareTo(BigDecimal.ZERO) >= 0
                    ? secondaryVal.setScale(4, RoundingMode.HALF_UP) : null;
            BigDecimal one = BigDecimal.ONE.setScale(4, RoundingMode.HALF_UP);
            return new NavPoint(navDate, one, one, profit10k, ann7d);
        }
        if (primaryVal == null || primaryVal.compareTo(BigDecimal.ZERO) <= 0) {
            return null;
        }
        BigDecimal nav = primaryVal.setScale(4, RoundingMode.HALF_UP);
        BigDecimal navAcc = secondaryVal != null && secondaryVal.compareTo(BigDecimal.ZERO) > 0
                ? secondaryVal.setScale(4, RoundingMode.HALF_UP)
                : nav;
        return new NavPoint(navDate, nav, navAcc, null, null);
    }

    protected static String jsonText(JsonNode node, String key) {
        if (node == null) {
            return "";
        }
        JsonNode child = node.get(key);
        if (child == null || child.isNull() || child.isMissingNode()) {
            return "";
        }
        return child.isString() ? child.asString("") : child.asString("");
    }

    protected static BigDecimal parseDec(String text) {
        if (!StringUtils.hasText(text)) {
            return null;
        }
        try {
            return new BigDecimal(text.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    protected static LocalDate parseDatePrefix(String text) {
        if (!StringUtils.hasText(text) || text.trim().length() < 10) {
            return null;
        }
        try {
            return LocalDate.parse(text.trim().substring(0, 10));
        } catch (Exception ex) {
            return null;
        }
    }
}
