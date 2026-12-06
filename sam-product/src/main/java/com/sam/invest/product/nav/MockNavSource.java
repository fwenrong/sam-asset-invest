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
 * 模拟净值源（演示与本地兜底通道）。
 *
 * <p>仅供 {@code sam.nav.provider=mock} 或非生产环境开启 {@code sam.nav.fallback-to-mock=true}
 * 时，为 {@code 9xxxxx} 虚构演示产品在公开市场查无净值时兜底生成交易日净值；生产环境应关闭回退。
 */
@Component
@RequiredArgsConstructor
public class MockNavSource implements NavChannel {

    public static final String CHANNEL_CODE = "mock";
    private static final BigDecimal PROFIT_10K_MIN = new BigDecimal("0.5");
    private static final BigDecimal PROFIT_10K_SPAN = new BigDecimal("0.7");
    private static final int PRODUCT_TYPE_MONEY = 3;

    private final TradeCalendarService tradeCalendarService;
    private final SamNavProperties props;

    @Override
    public String name() {
        return CHANNEL_CODE;
    }

    @Override
    public String displayName() {
        return "本地模拟净值源（演示 9xxxxx 兜底）";
    }

    @Override
    public boolean isEnabled() {
        return props.isFallbackToMock() || CHANNEL_CODE.equalsIgnoreCase(props.getProvider());
    }

    @Override
    public String endpoint() {
        return "local://random-walk";
    }

    @Override
    public FetchOutcome fetchOutcome(ProductDO product, LocalDate lastNavDate) {
        if (!isEnabled()) {
            return FetchOutcome.fail("mock 通道已关闭（生产禁用）");
        }
        return FetchOutcome.ok(true, fetchAfter(product, lastNavDate));
    }

    @Override
    public List<NavPoint> fetchAfter(ProductDO product, LocalDate lastNavDate) {
        LocalDate latestTradingDay = tradeCalendarService.prevOrSameTradingDay(LocalDate.now());
        if (lastNavDate != null && !lastNavDate.isBefore(latestTradingDay)) {
            return List.of();
        }
        boolean moneyFund = product.getType() != null && product.getType() == PRODUCT_TYPE_MONEY;
        if (moneyFund) {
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
        double pct = ThreadLocalRandom.current().nextDouble(-vol.doubleValue(), vol.doubleValue());
        BigDecimal nav = prevNav.multiply(BigDecimal.ONE.add(BigDecimal.valueOf(pct)))
                .setScale(4, RoundingMode.HALF_UP);
        if (nav.compareTo(BigDecimal.ZERO) <= 0) {
            nav = prevNav;
        }
        BigDecimal navAcc = prevAcc.add(nav.subtract(prevNav)).setScale(4, RoundingMode.HALF_UP);
        return List.of(new NavPoint(latestTradingDay, nav, navAcc, null, null));
    }
}
