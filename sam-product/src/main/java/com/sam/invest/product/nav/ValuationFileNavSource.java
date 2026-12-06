package com.sam.invest.product.nav;

import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.system.service.TradeCalendarService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 外部托管行估值表 CSV/TXT 数据源（机构生产专用）。
 *
 * <p>支持本地共享目录（优先读取 {@code <dir>/<productCode>.csv}，否则读取 {@code <dir>/valuation.csv}）、
 * 单文件路径或内部 {@code http(s)://} 估值文件接口。
 * 标准列格式（支持逗号或竖线分隔）：
 * {@code productCode,navDate,nav,navAcc[,profit10k,annualized7d]}
 */
@Slf4j
@Component
public class ValuationFileNavSource extends AbstractNavChannel {

    public static final String CHANNEL_CODE = "valuation-file";

    public ValuationFileNavSource(SamNavProperties props, TradeCalendarService tradeCalendarService) {
        super(props, tradeCalendarService);
    }

    @Override
    public String name() {
        return CHANNEL_CODE;
    }

    @Override
    public String displayName() {
        return "外部托管行估值表（CSV/HTTP 文件源）";
    }

    @Override
    public boolean isEnabled() {
        var vf = props.getValuationFile();
        return vf != null && vf.isEnabled() && StringUtils.hasText(vf.getLocation());
    }

    @Override
    public String endpoint() {
        return props.getValuationFile() != null ? props.getValuationFile().getLocation() : "";
    }

    @Override
    public FetchOutcome fetchOutcome(ProductDO product, LocalDate lastNavDate) {
        if (!isEnabled()) {
            return FetchOutcome.fail("估值表文件渠道未启用");
        }
        String code = normalizeFundCode(product);
        if (!StringUtils.hasText(code)) {
            return FetchOutcome.fail("产品代码为空");
        }
        String loc = props.getValuationFile().getLocation().trim();
        try {
            String rawText;
            if (loc.startsWith("http://") || loc.startsWith("https://")) {
                String url = loc.contains("{code}") ? loc.replace("{code}", code) : loc;
                rawText = httpGet(url, null);
            } else {
                String normalized = loc.startsWith("file://") ? Path.of(java.net.URI.create(loc)).toString() : loc;
                Path path = Path.of(normalized);
                if (Files.isDirectory(path)) {
                    Path perProduct = path.resolve(code + ".csv");
                    Path shared = path.resolve("valuation.csv");
                    path = Files.exists(perProduct) ? perProduct : shared;
                }
                if (!Files.exists(path)) {
                    return FetchOutcome.ok(false, List.of());
                }
                rawText = Files.readString(path, StandardCharsets.UTF_8);
            }
            if (!StringUtils.hasText(rawText)) {
                return FetchOutcome.ok(false, List.of());
            }
            List<NavPoint> parsed = new ArrayList<>();
            for (String rawLine : rawText.split("\\r?\\n")) {
                String line = rawLine.trim();
                if (!StringUtils.hasText(line) || line.startsWith("#") || line.toLowerCase().startsWith("product")) {
                    continue;
                }
                String[] cols = line.contains("|") ? line.split("\\|", -1) : line.split(",", -1);
                if (cols.length < 3) {
                    continue;
                }
                if (!code.equalsIgnoreCase(cols[0].trim())) {
                    continue;
                }
                LocalDate navDate = parseDatePrefix(cols[1]);
                BigDecimal nav = parseDec(cols[2]);
                BigDecimal navAcc = cols.length > 3 ? parseDec(cols[3]) : null;
                BigDecimal p10k = cols.length > 4 ? parseDec(cols[4]) : null;
                BigDecimal ann7d = cols.length > 5 ? parseDec(cols[5]) : null;
                if (navDate != null) {
                    NavPoint pt = isMoneyFund(product)
                            ? buildPoint(product, navDate, p10k != null ? p10k : nav, ann7d != null ? ann7d : navAcc)
                            : buildPoint(product, navDate, nav, navAcc);
                    if (pt != null) {
                        parsed.add(pt);
                    }
                }
            }
            if (parsed.isEmpty()) {
                return FetchOutcome.ok(false, List.of());
            }
            return FetchOutcome.ok(true, filterAndSort(parsed, lastNavDate));
        } catch (Exception ex) {
            log.warn("[valuation-file] read failed for location={}: {}", loc, ex.getMessage());
            return FetchOutcome.fail(ex.getMessage());
        }
    }
}
