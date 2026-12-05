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
 * <p>日内波动 ±0.8%；货币型（type=3）净值恒为面值 1.0000，改为随机生成万份收益
 * （0.5~1.2 元/万份），七日年化由 NavSyncService 依据近 7 日万份收益均值计算；
 * 遵循交易日历：非交易日不生成行情净值，若当日休市则取最近已开市交易日校验是否已更新。
 * 演示数据与真实基金无关，产品代码使用 9xxxxx 虚构段。
 */
@Component
@RequiredArgsConstructor
public class MockNavSource implements NavSource {

    /** 货币型万份收益波动区间（元/万份） */
    private static final BigDecimal PROFIT_10K_MIN = new BigDecimal("0.5");
    private static final BigDecimal PROFIT_10K_SPAN = new BigDecimal("0.7");
    private static final int PRODUCT_TYPE_MONEY = 3;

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
        boolean moneyFund = product.getType() != null && product.getType() == PRODUCT_TYPE_MONEY;
        if (moneyFund) {
            // 货币型：面值 1.0000 不变，收益以万份收益表达（七日年化在同步侧按 7 日均值折算）
            BigDecimal profit10k = PROFIT_10K_MIN.add(
                    BigDecimal.valueOf(ThreadLocalRandom.current().nextDouble())
                            .multiply(PROFIT_10K_SPAN)).setScale(4, RoundingMode.HALF_UP);
            return List.of(new NavPoint(latestTradingDay,
                    BigDecimal.ONE.setScale(4, RoundingMode.HALF_UP),
                    product.getNavAcc() == null ? BigDecimal.ONE : product.getNavAcc(),
                    profit10k, null));
        }
        BigDecimal prevNav = product.getNav() == null ? BigDecimal.ONE : product.getNav();
        BigDecimal prevAcc = product.getNavAcc() == null ? prevNav : product.getNavAcc();

        BigDecimal vol = new BigDecimal("0.008");
        // 模拟日涨跌幅：[-vol, +vol]
        double pct = ThreadLocalRandom.current().nextDouble(-vol.doubleValue(), vol.doubleValue());
        BigDecimal nav = prevNav.multiply(BigDecimal.ONE.add(BigDecimal.valueOf(pct)))
                .setScale(4, RoundingMode.HALF_UP);
        if (nav.compareTo(BigDecimal.ZERO) <= 0) {
            nav = prevNav;
        }
        // 累计净值 = 上一累计净值 + 本日单位净值增量
        BigDecimal navAcc = prevAcc.add(nav.subtract(prevNav)).setScale(4, RoundingMode.HALF_UP);
        return List.of(new NavPoint(latestTradingDay, nav, navAcc, null, null));
    }
}
