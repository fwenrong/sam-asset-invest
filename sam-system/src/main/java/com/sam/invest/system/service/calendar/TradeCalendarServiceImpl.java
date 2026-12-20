package com.sam.invest.system.service.calendar;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.sam.invest.system.controller.calendar.vo.TradeCalendarDayRespVO;
import com.sam.invest.system.controller.calendar.vo.TradeCalendarSyncResultVO;
import com.sam.invest.system.controller.calendar.vo.TradeCalendarUpdateReqVO;
import com.sam.invest.system.controller.calendar.vo.TradeCalendarYearSummaryVO;
import com.sam.invest.system.controller.calendar.vo.TradeDateInfoVO;
import com.sam.invest.system.dal.dataobject.TradeCalendarDO;
import com.sam.invest.system.dal.dataobject.TradeCalendarSyncLogDO;
import com.sam.invest.system.dal.mysql.TradeCalendarMapper;
import com.sam.invest.system.dal.mysql.TradeCalendarSyncLogMapper;
import com.sam.invest.system.enums.ErrorCodeConstants;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.system.service.manager.SystemAdminManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem;

/**
 * A 股交易日历服务实现。
 *
 * <p>核心职责：
 * <ul>
 *   <li>初始化整年自然日（默认全部 is_trading=0 非交易日），再以 ashareapi 返回的开市日更新为交易日；</li>
 *   <li>外部 HTTP 调用在事务外执行，仅将批量落库纳入 {@link TransactionTemplate}，避免长事务占连接；</li>
 *   <li>维护按年份的内存有序缓存（{@link NavigableSet}），支撑微秒级 T / T+1 交易日计算，
 *       并在未同步年份（如未来跨年暂未发布日历）优雅降级为工作日周一~周五。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TradeCalendarServiceImpl implements TradeCalendarService {

    private static final int MIN_YEAR = 2000;
    private static final int MAX_YEAR = 2100;
    private static final String CACHE_VER_KEY_PREFIX = "sam:calendar:ver:";
    private static final Pattern MD_DATE_ROW_PATTERN = Pattern.compile(
            "^\\|\\s*(\\d{4}-\\d{2}-\\d{2})\\s*\\|\\s*([^|]+?)\\s*\\|\\s*([^|]*?)\\s*\\|\\s*([^|]*?)\\s*\\|\\s*([^|]*?)\\s*\\|\\s*([^|]*?)\\s*\\|?$");

    private final TradeCalendarMapper calendarMapper;
    private final TradeCalendarSyncLogMapper syncLogMapper;
    private final StringRedisTemplate stringRedisTemplate;
    private final SystemAdminManager systemAdminManager;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final ConcurrentHashMap<Integer, YearCache> yearCacheMap = new ConcurrentHashMap<>();
    private final Set<Integer> fallbackWarnedYears = ConcurrentHashMap.newKeySet();

    @Value("${sam.calendar.sync.base-url:https://api.ashareapi.com/v1/trade-calendar}")
    private String baseUrl;

    @Value("${sam.calendar.sync.szse-base-url:https://www.szse.cn/api/report/exchange/onepersistenthour/monthList}")
    private String szseBaseUrl;

    @Value("${sam.calendar.sync.holiday-cn-url:https://cdn.jsdelivr.net/gh/NateScarlet/holiday-cn@master/{year}.json}")
    private String holidayCnUrl;

    @Value("${sam.calendar.sync.timor-url:https://timor.tech/api/holiday/year/{year}}")
    private String timorUrl;

    @Value("${sam.calendar.sync.read-timeout-seconds:30}")
    private long readTimeoutSeconds;

    /** 申购/赎回/转换受理收市截点（HH:mm），默认 15:00；截点后受理自动归属下一交易日 */
    @Value("${sam.trade.cut-off:15:00}")
    private String cutOffTime;

    @Override
    public int initYearNonTrading(int year) {
        validateYear(year);
        int inserted = initYearNonTradingInternal(year);
        refreshYearCache(year);
        return inserted;
    }

    private int initYearNonTradingInternal(int year) {
        Set<LocalDate> existingDates = calendarMapper.selectList(
                        new LambdaQueryWrapper<TradeCalendarDO>()
                                .select(TradeCalendarDO::getCalDate)
                                .eq(TradeCalendarDO::getCalYear, year))
                .stream()
                .map(TradeCalendarDO::getCalDate)
                .collect(Collectors.toSet());

        String operator = getUsernameOrSystem();
        LocalDate cursor = LocalDate.of(year, 1, 1);
        LocalDate end = LocalDate.of(year, 12, 31);
        List<TradeCalendarDO> inserts = new ArrayList<>();
        while (!cursor.isAfter(end)) {
            if (!existingDates.contains(cursor)) {
                TradeCalendarDO row = new TradeCalendarDO();
                row.setCalDate(cursor);
                row.setCalYear(year);
                row.setDayOfWeek(cursor.getDayOfWeek().getValue());
                row.setIsTrading(0);
                row.setIsLastWeek(0);
                row.setIsLastMonth(0);
                row.setIsLastQuarter(0);
                row.setIsLastYear(0);
                row.setSource("init");
                row.setCreator(operator);
                row.setUpdater(operator);
                inserts.add(row);
            }
            cursor = cursor.plusDays(1);
        }
        systemAdminManager.saveCalendarInsertsAtomically(inserts);
        return inserts.size();
    }

    @Override
    public TradeCalendarSyncResultVO syncYear(int year, String triggerType, boolean force) {
        validateYear(year);
        long start = System.currentTimeMillis();

        // Step 1: 先确保整年自然日均已初始化为非交易日（即使接口尚未发布当年数据，日历骨架也可展示/手工调整）
        int initializedCount = initYearNonTrading(year);

        // Step 2: 事务外多源降级拉取开市日（ashareapi -> szse -> holiday-cn -> timor）
        FetchOutcome fetch;
        try {
            fetch = fetchOpenDaysWithFallback(year);
        } catch (Exception ex) {
            int cost = (int) (System.currentTimeMillis() - start);
            String errMsg = "同步证券交易日历失败: " + ex.getMessage();
            log.warn("[syncYear] year={}, trigger={}, {}", year, triggerType, errMsg, ex);
            saveSyncLog(year, triggerType, 0, false, truncate(errMsg, 480), cost);
            return new TradeCalendarSyncResultVO(year, false, initializedCount, 0, errMsg);
        }

        if (fetch.openDays().isEmpty()) {
            int cost = (int) (System.currentTimeMillis() - start);
            String msg = StringUtils.hasText(fetch.message())
                    ? "未获取到开市日数据（" + fetch.message() + "）"
                    : "全部日历接口均未返回开市日数据（可能尚未发布）";
            log.info("[syncYear] year={}, trigger={}, {}", year, triggerType, msg);
            saveSyncLog(year, triggerType, 0, false, truncate(msg, 480), cost);
            return new TradeCalendarSyncResultVO(year, false, initializedCount, 0, msg);
        }

        // Step 3: 事务外算好差量更新清单，再通过 Manager 最小原子批量提交
        Map<LocalDate, OpenDayMeta> openDayMap = fetch.openDays();
        String syncSource = StringUtils.hasText(fetch.source()) ? fetch.source() : "ashareapi";
        String operator = getUsernameOrSystem();
        List<TradeCalendarDO> yearRows = calendarMapper.selectList(
                new LambdaQueryWrapper<TradeCalendarDO>()
                        .eq(TradeCalendarDO::getCalYear, year));
        List<TradeCalendarDO> updates = new ArrayList<>();
        for (TradeCalendarDO row : yearRows) {
            boolean isManual = "manual".equalsIgnoreCase(row.getSource());
            if (!force && isManual) {
                continue;
            }
            OpenDayMeta meta = openDayMap.get(row.getCalDate());
            int targetTrading = meta != null ? 1 : 0;
            int lw = meta != null && meta.lastWeek() ? 1 : 0;
            int lm = meta != null && meta.lastMonth() ? 1 : 0;
            int lq = meta != null && meta.lastQuarter() ? 1 : 0;
            int ly = meta != null && meta.lastYear() ? 1 : 0;
            if (!Integer.valueOf(targetTrading).equals(row.getIsTrading())
                    || !Integer.valueOf(lw).equals(row.getIsLastWeek())
                    || !Integer.valueOf(lm).equals(row.getIsLastMonth())
                    || !Integer.valueOf(lq).equals(row.getIsLastQuarter())
                    || !Integer.valueOf(ly).equals(row.getIsLastYear())
                    || !syncSource.equals(row.getSource())) {
                row.setIsTrading(targetTrading);
                row.setIsLastWeek(lw);
                row.setIsLastMonth(lm);
                row.setIsLastQuarter(lq);
                row.setIsLastYear(ly);
                row.setSource(syncSource);
                row.setUpdater(operator);
                updates.add(row);
            }
        }
        systemAdminManager.updateCalendarBatchAtomically(updates);

        refreshYearCache(year);
        int cost = (int) (System.currentTimeMillis() - start);
        String sourceTip = StringUtils.hasText(fetch.sourceLabel()) ? "（数据源：" + fetch.sourceLabel() + "）" : "";
        String okMsg = "同步完成" + sourceTip + "，共更新开市交易日 " + openDayMap.size() + " 天"
                + (initializedCount > 0 ? "（新初始化自然日 " + initializedCount + " 天）" : "");
        saveSyncLog(year, triggerType, openDayMap.size(), true, okMsg, cost);
        log.info("[syncYear] year={}, trigger={}, source={}, tradingDays={}, cost={}ms",
                year, triggerType, syncSource, openDayMap.size(), cost);
        return new TradeCalendarSyncResultVO(year, true, initializedCount, openDayMap.size(), okMsg);
    }

    @Override
    public long countTradingDays(int year) {
        return calendarMapper.selectCount(new LambdaQueryWrapper<TradeCalendarDO>()
                .eq(TradeCalendarDO::getCalYear, year)
                .eq(TradeCalendarDO::getIsTrading, 1));
    }

    @Override
    public void updateDay(TradeCalendarUpdateReqVO reqVO) {
        TradeCalendarDO existing = calendarMapper.selectOne(new LambdaQueryWrapper<TradeCalendarDO>()
                .eq(TradeCalendarDO::getCalDate, reqVO.getCalDate()));
        if (existing == null) {
            throw ErrorCodeConstants.CALENDAR_DATE_NOT_EXISTS.exception();
        }
        String operator = getUsernameOrSystem();
        LambdaUpdateWrapper<TradeCalendarDO> update = new LambdaUpdateWrapper<TradeCalendarDO>()
                .eq(TradeCalendarDO::getId, existing.getId())
                .set(TradeCalendarDO::getIsTrading, reqVO.getIsTrading())
                .set(TradeCalendarDO::getSource, "manual")
                .set(TradeCalendarDO::getRemark, reqVO.getRemark())
                .set(TradeCalendarDO::getUpdater, operator);
        if (reqVO.getIsTrading() == 0) {
            update.set(TradeCalendarDO::getIsLastWeek, 0)
                    .set(TradeCalendarDO::getIsLastMonth, 0)
                    .set(TradeCalendarDO::getIsLastQuarter, 0)
                    .set(TradeCalendarDO::getIsLastYear, 0);
        }
        calendarMapper.update(null, update);
        refreshYearCache(existing.getCalYear());
    }

    @Override
    public List<TradeCalendarDayRespVO> listMonthDays(int year, int month) {
        validateYear(year);
        if (month < 1 || month > 12) {
            throw ErrorCodeConstants.CALENDAR_YEAR_INVALID.exception();
        }
        YearMonth ym = YearMonth.of(year, month);
        List<TradeCalendarDO> rows = calendarMapper.selectList(new LambdaQueryWrapper<TradeCalendarDO>()
                .ge(TradeCalendarDO::getCalDate, ym.atDay(1))
                .le(TradeCalendarDO::getCalDate, ym.atEndOfMonth())
                .orderByAsc(TradeCalendarDO::getCalDate));
        return rows.stream().map(this::toDayRespVO).toList();
    }

    @Override
    public TradeCalendarYearSummaryVO getYearSummary(int year) {
        validateYear(year);
        long total = calendarMapper.selectCount(new LambdaQueryWrapper<TradeCalendarDO>()
                .eq(TradeCalendarDO::getCalYear, year));
        long trading = calendarMapper.selectCount(new LambdaQueryWrapper<TradeCalendarDO>()
                .eq(TradeCalendarDO::getCalYear, year)
                .eq(TradeCalendarDO::getIsTrading, 1));
        TradeCalendarSyncLogDO lastLog = syncLogMapper.selectOne(new LambdaQueryWrapper<TradeCalendarSyncLogDO>()
                .eq(TradeCalendarSyncLogDO::getSyncYear, year)
                .orderByDesc(TradeCalendarSyncLogDO::getId)
                .last("LIMIT 1"));
        return new TradeCalendarYearSummaryVO(
                year,
                total,
                trading,
                Math.max(0L, total - trading),
                lastLog != null ? lastLog.getCreateTime() : null,
                lastLog != null ? lastLog.getMessage() : null,
                lastLog != null ? lastLog.getSuccess() : null);
    }

    @Override
    public List<TradeCalendarSyncLogDO> listSyncLogs(Integer year, int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 100);
        return syncLogMapper.selectList(new LambdaQueryWrapper<TradeCalendarSyncLogDO>()
                .eq(year != null, TradeCalendarSyncLogDO::getSyncYear, year)
                .orderByDesc(TradeCalendarSyncLogDO::getId)
                .last("LIMIT " + safeLimit));
    }

    @Override
    public boolean isTradingDay(LocalDate date) {
        if (date == null) {
            return false;
        }
        YearCache cache = getOrLoadYearCache(date.getYear());
        if (cache.initialized()) {
            return cache.tradingDays().contains(date);
        }
        warnFallbackIfNeeded(date.getYear());
        return isWeekday(date);
    }

    @Override
    public LocalDate nextOrSameTradingDay(LocalDate date) {
        if (date == null) {
            return LocalDate.now();
        }
        LocalDate cursor = date;
        for (int guard = 0; guard < 366; guard++) {
            YearCache cache = getOrLoadYearCache(cursor.getYear());
            if (!cache.tradingDays().isEmpty()) {
                LocalDate hit = cache.tradingDays().ceiling(cursor);
                if (hit != null) {
                    return hit;
                }
                // 当年剩余日期均已休市（例如年底 12-31 之后），跨入下一年继续查找
                cursor = LocalDate.of(cursor.getYear() + 1, 1, 1);
            } else {
                // 尚未发布开市日（如跨入下一年但 12 月尚未同步或全部为 0）时按工作日兜底，避免无限跳过整年
                warnFallbackIfNeeded(cursor.getYear());
                if (isWeekday(cursor)) {
                    return cursor;
                }
                cursor = cursor.plusDays(1);
            }
        }
        return date;
    }

    @Override
    public LocalDate addTradingDays(LocalDate baseDate, int tradingDays) {
        LocalDate cursor = nextOrSameTradingDay(baseDate == null ? LocalDate.now() : baseDate);
        if (tradingDays <= 0) {
            return cursor;
        }
        for (int i = 0; i < tradingDays; i++) {
            cursor = nextOrSameTradingDay(cursor.plusDays(1));
        }
        return cursor;
    }

    @Override
    public LocalDate prevOrSameTradingDay(LocalDate date) {
        if (date == null) {
            return LocalDate.now();
        }
        LocalDate cursor = date;
        for (int guard = 0; guard < 366; guard++) {
            YearCache cache = getOrLoadYearCache(cursor.getYear());
            if (!cache.tradingDays().isEmpty()) {
                LocalDate hit = cache.tradingDays().floor(cursor);
                if (hit != null) {
                    return hit;
                }
                cursor = LocalDate.of(cursor.getYear() - 1, 12, 31);
            } else {
                warnFallbackIfNeeded(cursor.getYear());
                if (isWeekday(cursor)) {
                    return cursor;
                }
                cursor = cursor.minusDays(1);
            }
        }
        return date;
    }

    @Override
    public LocalDate resolveApplyDate(LocalDate baseDate, java.time.LocalDateTime now) {
        LocalDate target = baseDate == null ? LocalDate.now() : baseDate;
        java.time.LocalDateTime moment = now == null ? java.time.LocalDateTime.now() : now;
        LocalDate applyDate = nextOrSameTradingDay(target);
        // 仅当「当日即为归属日且已过收市截点」时顺延；非交易日/休市日本就顺延，与截点无关
        boolean sameDay = applyDate.equals(target) && target.equals(moment.toLocalDate());
        if (sameDay && !moment.toLocalTime().isBefore(parseCutOff())) {
            return addTradingDays(applyDate, 1);
        }
        return applyDate;
    }

    private java.time.LocalTime parseCutOff() {
        try {
            return java.time.LocalTime.parse(StringUtils.hasText(cutOffTime) ? cutOffTime : "15:00");
        } catch (Exception ex) {
            log.warn("[resolveApplyDate] 非法收市截点配置 sam.trade.cut-off={}，回退 15:00", cutOffTime);
            return java.time.LocalTime.of(15, 0);
        }
    }

    @Override
    public TradeDateInfoVO getTradeDateInfo(LocalDate baseDate) {
        return getTradeDateInfo(baseDate, baseDate == null ? java.time.LocalTime.now() : null);
    }

    @Override
    public TradeDateInfoVO getTradeDateInfo(LocalDate baseDate, java.time.LocalTime time) {
        LocalDate target = baseDate == null ? LocalDate.now() : baseDate;
        YearCache cache = getOrLoadYearCache(target.getYear());
        boolean calendarReady = !cache.tradingDays().isEmpty();
        boolean trading = isTradingDay(target);
        boolean afterCutOff = time != null && trading && !time.isBefore(parseCutOff());
        LocalDate applyDate = time != null
                ? resolveApplyDate(target, java.time.LocalDateTime.of(target, time))
                : nextOrSameTradingDay(target);
        LocalDate confirmDate = addTradingDays(applyDate, 1);
        return new TradeDateInfoVO(target, trading, applyDate, confirmDate, calendarReady,
                getCutOffTimeText(), afterCutOff);
    }

    @Override
    public String getCutOffTimeText() {
        return StringUtils.hasText(cutOffTime) ? cutOffTime : "15:00";
    }

    @Override
    public void recordJobLog(int year, String triggerType, int tradingDays, boolean success, String message) {
        saveSyncLog(year, triggerType, tradingDays, success, truncate(message, 480), 0);
    }

    private YearCache getOrLoadYearCache(int year) {
        String remoteVer = readRemoteVersion(year);
        YearCache cached = yearCacheMap.get(year);
        if (cached != null && (remoteVer == null || remoteVer.equals(cached.version()))) {
            return cached;
        }
        YearCache reloaded = loadYearCache(year, remoteVer);
        yearCacheMap.put(year, reloaded);
        return reloaded;
    }

    private void refreshYearCache(int year) {
        String newVer = String.valueOf(System.nanoTime());
        try {
            stringRedisTemplate.opsForValue().set(CACHE_VER_KEY_PREFIX + year, newVer);
        } catch (Exception ex) {
            log.debug("[refreshYearCache] 写 Redis 缓存版本失败 year={}: {}", year, ex.getMessage());
        }
        yearCacheMap.put(year, loadYearCache(year, newVer));
    }

    private String readRemoteVersion(int year) {
        try {
            return stringRedisTemplate.opsForValue().get(CACHE_VER_KEY_PREFIX + year);
        } catch (Exception ex) {
            return null;
        }
    }

    private YearCache loadYearCache(int year, String version) {
        List<TradeCalendarDO> rows = calendarMapper.selectList(
                new LambdaQueryWrapper<TradeCalendarDO>()
                        .select(TradeCalendarDO::getCalDate, TradeCalendarDO::getIsTrading)
                        .eq(TradeCalendarDO::getCalYear, year));
        if (rows.isEmpty()) {
            return new YearCache(version, false, Collections.emptyNavigableSet());
        }
        TreeSet<LocalDate> tradingSet = new TreeSet<>();
        for (TradeCalendarDO row : rows) {
            if (Integer.valueOf(1).equals(row.getIsTrading()) && row.getCalDate() != null) {
                tradingSet.add(row.getCalDate());
            }
        }
        return new YearCache(version, true, Collections.unmodifiableNavigableSet(tradingSet));
    }

    private FetchOutcome fetchOpenDaysWithFallback(int year) {
        List<String> notes = new ArrayList<>();
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();

        if (StringUtils.hasText(baseUrl)) {
            try {
                FetchOutcome primary = fetchOpenDaysFromApi(client, year);
                if (!primary.openDays().isEmpty()) {
                    return primary;
                }
                notes.add("ashareapi: " + (StringUtils.hasText(primary.message()) ? primary.message() : "无数据"));
            } catch (Exception ex) {
                notes.add("ashareapi: " + ex.getMessage());
                log.warn("[syncYear] ashareapi 拉取失败 year={}: {}", year, ex.getMessage());
            }
        }

        if (StringUtils.hasText(szseBaseUrl)) {
            try {
                FetchOutcome szse = fetchOpenDaysFromSzse(client, year);
                if (!szse.openDays().isEmpty()) {
                    return szse;
                }
                notes.add("szse: " + (StringUtils.hasText(szse.message()) ? szse.message() : "未发布"));
            } catch (Exception ex) {
                notes.add("szse: " + ex.getMessage());
                log.warn("[syncYear] 深交所日历拉取失败 year={}: {}", year, ex.getMessage());
            }
        }

        if (StringUtils.hasText(holidayCnUrl)) {
            try {
                FetchOutcome hcn = fetchOpenDaysFromHolidayCn(client, year);
                if (!hcn.openDays().isEmpty()) {
                    return hcn;
                }
                notes.add("holiday-cn: " + (StringUtils.hasText(hcn.message()) ? hcn.message() : "无数据"));
            } catch (Exception ex) {
                notes.add("holiday-cn: " + ex.getMessage());
                log.warn("[syncYear] holiday-cn 节假日拉取失败 year={}: {}", year, ex.getMessage());
            }
        }

        if (StringUtils.hasText(timorUrl)) {
            try {
                FetchOutcome timor = fetchOpenDaysFromTimor(client, year);
                if (!timor.openDays().isEmpty()) {
                    return timor;
                }
                notes.add("timor: " + (StringUtils.hasText(timor.message()) ? timor.message() : "无数据"));
            } catch (Exception ex) {
                notes.add("timor: " + ex.getMessage());
                log.warn("[syncYear] timor 节假日拉取失败 year={}: {}", year, ex.getMessage());
            }
        }

        return new FetchOutcome(Map.of(), "", "", String.join("；", notes));
    }

    private String httpGet(HttpClient client, String url, String referer) throws Exception {
        long timeoutSec = readTimeoutSeconds > 0 ? readTimeoutSeconds : 15L;
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(timeoutSec))
                .header("Accept", "application/json")
                .header("User-Agent", "Mozilla/5.0");
        if (StringUtils.hasText(referer)) {
            builder.header("Referer", referer);
        }
        HttpResponse<String> response = client.send(builder.GET().build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IllegalStateException("HTTP " + response.statusCode());
        }
        return response.body();
    }

    private FetchOutcome fetchOpenDaysFromApi(HttpClient client, int year) throws Exception {
        String separator = baseUrl.contains("?") ? "&" : "?";
        String body = httpGet(client, baseUrl + separator + "year=" + year + "&trading_only=true", null);
        return parseApiPayload(year, body);
    }

    private FetchOutcome fetchOpenDaysFromSzse(HttpClient client, int year) throws Exception {
        String sep = szseBaseUrl.contains("?") ? "&" : "?";
        TreeSet<LocalDate> tradingDates = new TreeSet<>();
        for (int month = 1; month <= 12; month++) {
            String ym = String.format("%04d-%02d", year, month);
            String body = httpGet(client, szseBaseUrl + sep + "month=" + ym, "https://www.szse.cn/");
            JsonNode root = jsonMapper.readTree(body);
            JsonNode data = root.get("data");
            if (data == null || !data.isArray() || data.isEmpty()) {
                if (month == 1) {
                    return new FetchOutcome(Map.of(), "szse", "深交所月历", "当年数据尚未发布");
                }
                continue;
            }
            for (JsonNode row : data) {
                String dateStr = textOrEmpty(row, "jyrq", "date");
                String flag = textOrEmpty(row, "jybz");
                if (StringUtils.hasText(dateStr) && "1".equals(flag.trim())) {
                    LocalDate d = LocalDate.parse(dateStr.trim());
                    if (d.getYear() == year) {
                        tradingDates.add(d);
                    }
                }
            }
        }
        if (tradingDates.isEmpty()) {
            return new FetchOutcome(Map.of(), "szse", "深交所月历", "当年数据尚未发布");
        }
        return new FetchOutcome(buildOpenDayMetaMap(tradingDates), "szse", "深交所官网", null);
    }

    private FetchOutcome fetchOpenDaysFromHolidayCn(HttpClient client, int year) throws Exception {
        String url = holidayCnUrl.replace("{year}", String.valueOf(year));
        String body = httpGet(client, url, null);
        return parseHolidayCnPayload(year, body);
    }

    FetchOutcome parseHolidayCnPayload(int year, String body) {
        JsonNode root = jsonMapper.readTree(body);
        JsonNode days = root.get("days");
        if (days == null || !days.isArray() || days.isEmpty()) {
            return new FetchOutcome(Map.of(), "holiday-cn", "国务院节假日推算", "无节假日数据");
        }
        Set<LocalDate> offDays = new HashSet<>();
        for (JsonNode item : days) {
            if (!item.path("isOffDay").asBoolean(false)) {
                continue;
            }
            String dateStr = textOrEmpty(item, "date");
            if (StringUtils.hasText(dateStr)) {
                LocalDate d = LocalDate.parse(dateStr.trim());
                if (d.getYear() == year) {
                    offDays.add(d);
                }
            }
        }
        if (offDays.isEmpty()) {
            return new FetchOutcome(Map.of(), "holiday-cn", "国务院节假日推算", "未解析到有效休假日");
        }
        return new FetchOutcome(deriveTradingDaysExcludingHolidays(year, offDays), "holiday-cn", "国务院节假日推算", null);
    }

    private FetchOutcome fetchOpenDaysFromTimor(HttpClient client, int year) throws Exception {
        String url = timorUrl.replace("{year}", String.valueOf(year));
        String body = httpGet(client, url, null);
        return parseTimorPayload(year, body);
    }

    FetchOutcome parseTimorPayload(int year, String body) {
        JsonNode root = jsonMapper.readTree(body);
        if (root.path("code").asInt(-1) != 0) {
            return new FetchOutcome(Map.of(), "timor", "节假日接口推算", "code=" + root.path("code").asInt(-1));
        }
        JsonNode holidayMap = root.get("holiday");
        if (holidayMap == null || !holidayMap.isObject() || holidayMap.isEmpty()) {
            return new FetchOutcome(Map.of(), "timor", "节假日接口推算", "无节假日数据");
        }
        Set<LocalDate> offDays = new HashSet<>();
        for (JsonNode item : holidayMap) {
            if (!item.path("holiday").asBoolean(false)) {
                continue;
            }
            String dateStr = textOrEmpty(item, "date");
            if (StringUtils.hasText(dateStr)) {
                LocalDate d = LocalDate.parse(dateStr.trim());
                if (d.getYear() == year) {
                    offDays.add(d);
                }
            }
        }
        if (offDays.isEmpty()) {
            return new FetchOutcome(Map.of(), "timor", "节假日接口推算", "未解析到有效休假日");
        }
        return new FetchOutcome(deriveTradingDaysExcludingHolidays(year, offDays), "timor", "节假日接口推算", null);
    }

    /**
     * 依据中国证券交易所规则：周一至周五且不在法定节假日休假名单内的日期为开市交易日
     * （周末调休补班日证券市场仍休市）。
     */
    Map<LocalDate, OpenDayMeta> deriveTradingDaysExcludingHolidays(int year, Set<LocalDate> offDays) {
        TreeSet<LocalDate> tradingDates = new TreeSet<>();
        LocalDate cursor = LocalDate.of(year, 1, 1);
        LocalDate end = LocalDate.of(year, 12, 31);
        while (!cursor.isAfter(end)) {
            if (isWeekday(cursor) && !offDays.contains(cursor)) {
                tradingDates.add(cursor);
            }
            cursor = cursor.plusDays(1);
        }
        return buildOpenDayMetaMap(tradingDates);
    }

    Map<LocalDate, OpenDayMeta> buildOpenDayMetaMap(TreeSet<LocalDate> tradingDates) {
        Map<LocalDate, OpenDayMeta> result = new HashMap<>(tradingDates.size() * 2);
        for (LocalDate d : tradingDates) {
            LocalDate next = tradingDates.higher(d);
            LocalDate sunday = d.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
            boolean lastWeek = next == null || next.isAfter(sunday);
            boolean lastMonth = next == null || d.getMonthValue() != next.getMonthValue();
            boolean lastQuarter = next == null || ((d.getMonthValue() - 1) / 3) != ((next.getMonthValue() - 1) / 3);
            boolean lastYear = next == null;
            result.put(d, new OpenDayMeta(lastWeek, lastMonth, lastQuarter, lastYear));
        }
        return result;
    }

    /**
     * 解析 ashareapi 返回包：
     * 优先读取 structured（兼容二维数组 [[{...}]] 与一维数组 [{...}]，兼容中英文字段名），
     * 若无 structured 则尝试解析 data 中的 Markdown 表格。
     */
    private FetchOutcome parseApiPayload(int year, String body) {
        JsonNode root = jsonMapper.readTree(body);
        if (!root.path("ok").asBoolean(false)) {
            String err = textOrEmpty(root, "message", "error", "data");
            return new FetchOutcome(Map.of(), "ashareapi", "ashareapi", "ok=false " + err);
        }

        Map<LocalDate, OpenDayMeta> result = new HashMap<>();
        JsonNode structured = root.get("structured");
        if (structured != null && structured.isArray()) {
            for (JsonNode item : structured) {
                if (item.isArray()) {
                    for (JsonNode row : item) {
                        collectStructuredRow(year, row, result);
                    }
                } else if (item.isObject()) {
                    collectStructuredRow(year, item, result);
                }
            }
        }

        if (result.isEmpty()) {
            String dataText = textOrEmpty(root, "data");
            if (dataText.contains("|")) {
                parseMarkdownTable(year, dataText, result);
            }
            if (result.isEmpty()) {
                return new FetchOutcome(Map.of(), "ashareapi", "ashareapi", dataText);
            }
        }
        return new FetchOutcome(result, "ashareapi", "ashareapi", null);
    }

    private void collectStructuredRow(int year, JsonNode row, Map<LocalDate, OpenDayMeta> target) {
        if (row == null || !row.isObject()) {
            return;
        }
        String dateStr = textOrEmpty(row, "日期", "trade_date", "cal_date", "date");
        if (!StringUtils.hasText(dateStr)) {
            return;
        }
        LocalDate date = LocalDate.parse(dateStr.trim());
        if (date.getYear() != year) {
            return;
        }
        boolean trading = isTruthy(row, "是否交易日", "is_trading");
        if (!trading) {
            return;
        }
        target.put(date, new OpenDayMeta(
                isTruthy(row, "本周最后交易日", "is_last_week"),
                isTruthy(row, "本月最后交易日", "is_last_month"),
                isTruthy(row, "本季最后交易日", "is_last_quarter"),
                isTruthy(row, "本年最后交易日", "is_last_year")));
    }

    private void parseMarkdownTable(int year, String markdown, Map<LocalDate, OpenDayMeta> target) {
        for (String line : markdown.split("\\r?\\n")) {
            Matcher m = MD_DATE_ROW_PATTERN.matcher(line.trim());
            if (!m.matches()) {
                continue;
            }
            LocalDate date = LocalDate.parse(m.group(1).trim());
            if (date.getYear() != year || !isTruthyText(m.group(2))) {
                continue;
            }
            // Markdown 列顺序：日期 | 是否交易日 | 本周最后交易日 | 本季最后交易日 | 本年最后交易日 | 本月最后交易日
            target.put(date, new OpenDayMeta(
                    isTruthyText(m.group(3)),
                    isTruthyText(m.group(6)),
                    isTruthyText(m.group(4)),
                    isTruthyText(m.group(5))));
        }
    }

    private String textOrEmpty(JsonNode node, String... keys) {
        for (String key : keys) {
            JsonNode child = node.get(key);
            if (child != null && !child.isNull() && !child.isMissingNode()) {
                String val = child.asString("");
                if (StringUtils.hasText(val)) {
                    return val;
                }
            }
        }
        return "";
    }

    private boolean isTruthy(JsonNode node, String... keys) {
        for (String key : keys) {
            JsonNode child = node.get(key);
            if (child == null || child.isNull() || child.isMissingNode()) {
                continue;
            }
            if (child.isBoolean()) {
                return child.asBoolean(false);
            }
            return isTruthyText(child.asString(""));
        }
        return false;
    }

    private boolean isTruthyText(String raw) {
        if (!StringUtils.hasText(raw)) {
            return false;
        }
        String s = raw.trim();
        return "是".equals(s) || "true".equalsIgnoreCase(s) || "1".equals(s);
    }

    private void saveSyncLog(int year, String triggerType, int tradingDays, boolean success, String message, int costMs) {
        TradeCalendarSyncLogDO logRow = new TradeCalendarSyncLogDO();
        logRow.setSyncYear(year);
        logRow.setTriggerType(triggerType);
        logRow.setTradingDays(tradingDays);
        logRow.setSuccess(success ? 1 : 0);
        logRow.setMessage(message);
        logRow.setCostMs(costMs);
        logRow.setCreator(getUsernameOrSystem());
        syncLogMapper.insert(logRow);
    }

    private TradeCalendarDayRespVO toDayRespVO(TradeCalendarDO row) {
        TradeCalendarDayRespVO vo = new TradeCalendarDayRespVO();
        vo.setId(row.getId());
        vo.setCalDate(row.getCalDate());
        vo.setCalYear(row.getCalYear());
        vo.setDayOfWeek(row.getDayOfWeek());
        vo.setIsTrading(row.getIsTrading());
        vo.setIsLastWeek(row.getIsLastWeek());
        vo.setIsLastMonth(row.getIsLastMonth());
        vo.setIsLastQuarter(row.getIsLastQuarter());
        vo.setIsLastYear(row.getIsLastYear());
        vo.setSource(row.getSource());
        vo.setRemark(row.getRemark());
        return vo;
    }

    private void validateYear(int year) {
        if (year < MIN_YEAR || year > MAX_YEAR) {
            throw ErrorCodeConstants.CALENDAR_YEAR_INVALID.exception();
        }
    }

    private boolean isWeekday(LocalDate date) {
        DayOfWeek dow = date.getDayOfWeek();
        return dow != DayOfWeek.SATURDAY && dow != DayOfWeek.SUNDAY;
    }

    private void warnFallbackIfNeeded(int year) {
        if (fallbackWarnedYears.add(year)) {
            log.warn("[tradeCalendar] {} 年交易日历暂未完成开市日同步，当前临时按周一~周五工作日降级处理", year);
        }
    }

    private String truncate(String s, int max) {
        if (s == null || s.length() <= max) {
            return s;
        }
        return s.substring(0, max);
    }

    private record YearCache(String version, boolean initialized, NavigableSet<LocalDate> tradingDays) {
    }

    record OpenDayMeta(boolean lastWeek, boolean lastMonth, boolean lastQuarter, boolean lastYear) {
    }

    record FetchOutcome(Map<LocalDate, OpenDayMeta> openDays, String source, String sourceLabel, String message) {
    }
}
