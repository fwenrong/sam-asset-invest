package com.sam.invest.product.nav;

import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.system.service.TradeCalendarService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 模拟净值源：以上一条净值为基础生成最新交易日净值。
 *
 * <p>日内波动 ±0.8%（货币型 ±0.02%），累计净值同步累加日涨幅部分；
 * 遵循交易日历：非交易日不生成行情净值，若当日休市则取最近已开市交易日校验是否已更新。
 * 演示数据与真实基金无关，产品代码使用 9xxxxx 虚构段。
 */
@Component
@RequiredArgsConstructor
public class MockNavSource implements NavSource {

    /** 货币型日波动上限 */
    private static final BigDecimal MONEY_MARKET_VOL = new BigDecimal("0.0002");

    private final TradeCalendarService tradeCalendarService;

    @Override
    public String name() {
        return "mock";
    }

    @Override
    public List<NavPoint> fetchAfter(ProductDO product, LocalDate lastNavDate) {
        LocalDate latestTradingDay = tradeCalendarService.prevOrSameTradingDay(LocalDate.now());
        if (lastNavDate != null && !lastNavDate.isBefore(latestTradingDay)) {
            // 最新交易日净值已同步，非交易日不重复生成假净值
            return List.of();
        }
        BigDecimal prevNav = product.getNav() == null ? BigDecimal.ONE : product.getNav();
        BigDecimal prevAcc = product.getNavAcc() == null ? prevNav : product.getNavAcc();

        BigDecimal vol = product.getType() != null && product.getType() == 3
                ? MONEY_MARKET_VOL
                : new BigDecimal("0.008");
        // 模拟日涨跌幅：[-vol, +vol]
        double pct = ThreadLocalRandom.current().nextDouble(-vol.doubleValue(), vol.doubleValue());
        BigDecimal nav = prevNav.multiply(BigDecimal.ONE.add(BigDecimal.valueOf(pct)))
                .setScale(4, RoundingMode.HALF_UP);
        if (nav.compareTo(BigDecimal.ZERO) <= 0) {
            nav = prevNav;
        }
        // 累计净值 = 上一累计净值 + 本日单位净值增量
        BigDecimal navAcc = prevAcc.add(nav.subtract(prevNav)).setScale(4, RoundingMode.HALF_UP);
        return List.of(new NavPoint(latestTradingDay, nav, navAcc));
    }
}
