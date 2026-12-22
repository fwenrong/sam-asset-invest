package com.sam.invest.exchange.quote;

import com.sam.invest.exchange.dal.dataobject.ExchangeQuoteSnapshotDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeSecurityDO;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 本地模拟五档实时行情适配器（按证券 Tick 与涨跌幅边界生成合法五档盘口）。
 */
@Component
public class MockMarketQuoteAdapter implements MarketQuoteAdapter {

    @Override
    public String channelCode() {
        return "MOCK";
    }

    @Override
    public ExchangeQuoteSnapshotDO fetchQuote(ExchangeSecurityDO sec, ExchangeQuoteSnapshotDO prev) {
        BigDecimal tick = sec.getTickSize() != null && sec.getTickSize().compareTo(BigDecimal.ZERO) > 0
                ? sec.getTickSize() : new BigDecimal("0.01");
        int scale = Math.max(0, tick.stripTrailingZeros().scale());
        BigDecimal prevClose = sec.getPrevClose() != null && sec.getPrevClose().compareTo(BigDecimal.ZERO) > 0
                ? sec.getPrevClose() : BigDecimal.TEN;

        BigDecimal upper = sec.getPriceLimitPct() != null && sec.getPriceLimitPct().compareTo(BigDecimal.ZERO) > 0
                ? roundTick(prevClose.multiply(BigDecimal.ONE.add(sec.getPriceLimitPct())), tick, scale)
                : prevClose.multiply(new BigDecimal("2"));
        BigDecimal lower = sec.getPriceLimitPct() != null && sec.getPriceLimitPct().compareTo(BigDecimal.ZERO) > 0
                ? roundTick(prevClose.multiply(BigDecimal.ONE.subtract(sec.getPriceLimitPct())), tick, scale).max(tick)
                : tick;

        BigDecimal base = prev != null && prev.getLastPrice() != null && prev.getLastPrice().compareTo(BigDecimal.ZERO) > 0
                ? prev.getLastPrice() : prevClose;
        int stepDelta = ThreadLocalRandom.current().nextInt(-3, 4);
        BigDecimal last = base.add(tick.multiply(BigDecimal.valueOf(stepDelta)));
        if (last.compareTo(upper) > 0) last = upper;
        if (last.compareTo(lower) < 0) last = lower;
        last = roundTick(last, tick, scale);

        ExchangeQuoteSnapshotDO snap = new ExchangeQuoteSnapshotDO();
        snap.setExchange(sec.getExchange());
        snap.setSecurityCode(sec.getSecurityCode());
        snap.setSourceCode(channelCode());
        snap.setLastPrice(last);
        snap.setPrevClose(prevClose.setScale(scale, RoundingMode.HALF_UP));
        snap.setOpenPrice(prev != null && prev.getOpenPrice() != null ? prev.getOpenPrice() : prevClose);
        BigDecimal high = prev != null && prev.getHighPrice() != null ? prev.getHighPrice().max(last) : last;
        BigDecimal low = prev != null && prev.getLowPrice() != null && prev.getLowPrice().compareTo(BigDecimal.ZERO) > 0
                ? prev.getLowPrice().min(last) : last;
        snap.setHighPrice(high);
        snap.setLowPrice(low);
        snap.setUpperLimit(upper);
        snap.setLowerLimit(lower);

        snap.setBid1Price(clamp(last.subtract(tick), lower, upper, scale));
        snap.setBid2Price(clamp(last.subtract(tick.multiply(BigDecimal.valueOf(2))), lower, upper, scale));
        snap.setBid3Price(clamp(last.subtract(tick.multiply(BigDecimal.valueOf(3))), lower, upper, scale));
        snap.setBid4Price(clamp(last.subtract(tick.multiply(BigDecimal.valueOf(4))), lower, upper, scale));
        snap.setBid5Price(clamp(last.subtract(tick.multiply(BigDecimal.valueOf(5))), lower, upper, scale));

        snap.setAsk1Price(clamp(last, lower, upper, scale));
        snap.setAsk2Price(clamp(last.add(tick), lower, upper, scale));
        snap.setAsk3Price(clamp(last.add(tick.multiply(BigDecimal.valueOf(2))), lower, upper, scale));
        snap.setAsk4Price(clamp(last.add(tick.multiply(BigDecimal.valueOf(3))), lower, upper, scale));
        snap.setAsk5Price(clamp(last.add(tick.multiply(BigDecimal.valueOf(4))), lower, upper, scale));

        ThreadLocalRandom r = ThreadLocalRandom.current();
        long lot = sec.getBuyLotSize() != null && sec.getBuyLotSize() > 0 ? sec.getBuyLotSize() : 100L;
        snap.setBid1Vol(lot * r.nextInt(5, 30));
        snap.setBid2Vol(lot * r.nextInt(5, 40));
        snap.setBid3Vol(lot * r.nextInt(5, 50));
        snap.setBid4Vol(lot * r.nextInt(5, 50));
        snap.setBid5Vol(lot * r.nextInt(5, 60));
        snap.setAsk1Vol(lot * r.nextInt(5, 30));
        snap.setAsk2Vol(lot * r.nextInt(5, 40));
        snap.setAsk3Vol(lot * r.nextInt(5, 50));
        snap.setAsk4Vol(lot * r.nextInt(5, 50));
        snap.setAsk5Vol(lot * r.nextInt(5, 60));

        long addVol = lot * r.nextInt(10, 80);
        long prevVol = prev != null && prev.getVolume() != null ? prev.getVolume() : 0L;
        long prevTurn = prev != null && prev.getTurnoverFen() != null ? prev.getTurnoverFen() : 0L;
        snap.setVolume(prevVol + addVol);
        snap.setTurnoverFen(prevTurn + last.multiply(BigDecimal.valueOf(addVol)).multiply(BigDecimal.valueOf(100))
                .setScale(0, RoundingMode.HALF_UP).longValue());
        snap.setQuoteTime(LocalDateTime.now());
        return snap;
    }

    private BigDecimal roundTick(BigDecimal val, BigDecimal tick, int scale) {
        return val.divide(tick, 0, RoundingMode.HALF_UP).multiply(tick).setScale(scale, RoundingMode.HALF_UP);
    }

    private BigDecimal clamp(BigDecimal val, BigDecimal min, BigDecimal max, int scale) {
        if (val.compareTo(min) < 0) return min.setScale(scale, RoundingMode.HALF_UP);
        if (val.compareTo(max) > 0) return max.setScale(scale, RoundingMode.HALF_UP);
        return val.setScale(scale, RoundingMode.HALF_UP);
    }
}
