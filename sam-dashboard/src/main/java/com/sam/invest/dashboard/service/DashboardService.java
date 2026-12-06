package com.sam.invest.dashboard.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.dashboard.vo.DashboardSummaryRespVO;
import com.sam.invest.dividend.dal.dataobject.DividendPlanDO;
import com.sam.invest.dividend.dal.mysql.DividendPlanMapper;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.dal.dataobject.ProductNavDO;
import com.sam.invest.product.dal.mysql.ProductMapper;
import com.sam.invest.product.dal.mysql.ProductNavMapper;
import com.sam.invest.settlement.dal.dataobject.BillAggRow;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.dal.mysql.SettlementBillMapper;
import com.sam.invest.trade.dal.dataobject.OrderDayAggRow;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.dal.mysql.TradeOrderMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 工作台聚合服务：提供 KPI、多维度净值走势查询、按产品类型规模分布与实时运营动态。
 */
@Service
@RequiredArgsConstructor
public class DashboardService {

    private final ProductMapper productMapper;
    private final ProductNavMapper productNavMapper;
    private final TradeOrderMapper tradeOrderMapper;
    private final SettlementBillMapper settlementBillMapper;
    private final DividendPlanMapper dividendPlanMapper;

    /** Hero KPI + 待办 */
    public DashboardSummaryRespVO getSummary() {
        LocalDate today = LocalDate.now();
        List<ProductDO> products = productMapper.selectList(null);

        long totalScale = products.stream()
                .mapToLong(p -> p.getScale() == null ? 0L : p.getScale())
                .sum();

        OrderDayAggRow todayAgg = tradeOrderMapper.aggregateByDate(today);
        long todayPurchase = todayAgg == null || todayAgg.getPurchase() == null ? 0L : todayAgg.getPurchase().longValue();
        long todayRedeem = todayAgg == null || todayAgg.getRedeem() == null ? 0L : todayAgg.getRedeem().longValue();

        long pendingPayCnt = 0;
        long pendingRedeemCnt = 0;
        long transferredRedeemCnt = 0;
        for (BillAggRow row : settlementBillMapper.aggregateByBizStatus()) {
            long cnt = row.getCnt() == null ? 0L : row.getCnt();
            if (row.getBizType() != null && row.getBizType() == 0 && "PENDING".equals(row.getStatus())) {
                pendingPayCnt = cnt;
            } else if (row.getBizType() != null && row.getBizType() == 1) {
                if ("PENDING".equals(row.getStatus())) {
                    pendingRedeemCnt = cnt;
                } else if ("TRANSFERRED".equals(row.getStatus())) {
                    transferredRedeemCnt = cnt;
                }
            }
        }
        Long purchaseToConfirm = tradeOrderMapper.selectCount(new LambdaQueryWrapper<TradeOrderDO>()
                .eq(TradeOrderDO::getBizType, 0).eq(TradeOrderDO::getStatus, "PAID"));
        Long redeemToConfirm = tradeOrderMapper.selectCount(new LambdaQueryWrapper<TradeOrderDO>()
                .eq(TradeOrderDO::getBizType, 1).eq(TradeOrderDO::getStatus, "SUBMIT"));
        Long purchaseToRegister = tradeOrderMapper.selectCount(new LambdaQueryWrapper<TradeOrderDO>()
                .eq(TradeOrderDO::getBizType, 0).eq(TradeOrderDO::getStatus, "CONFIRMED"));
        Long dividendToPay = dividendPlanMapper.selectCount(new LambdaQueryWrapper<DividendPlanDO>()
                .eq(DividendPlanDO::getStatus, "GENERATED"));

        DashboardSummaryRespVO vo = new DashboardSummaryRespVO();
        vo.setTotalScale(totalScale);
        vo.setTodayPurchase(todayPurchase);
        vo.setTodayRedeem(todayRedeem);
        vo.setTodoPayBills((int) Math.min(Integer.MAX_VALUE, pendingPayCnt));
        vo.setTodoRedeemBills((int) Math.min(Integer.MAX_VALUE, pendingRedeemCnt + transferredRedeemCnt));
        vo.setTodoShareConfirm((purchaseToConfirm == null ? 0 : purchaseToConfirm.intValue())
                + (redeemToConfirm == null ? 0 : redeemToConfirm.intValue()));
        vo.setTodoRegister(purchaseToRegister == null ? 0 : purchaseToRegister.intValue());
        vo.setTodoDividend(dividendToPay == null ? 0 : dividendToPay.intValue());

        List<DashboardSummaryRespVO.TodoItem> todos = new ArrayList<>();
        if (vo.getTodoPayBills() > 0) {
            todos.add(todo("缴款到账确认", vo.getTodoPayBills() + " 笔缴款单待确认到账", "/settlement"));
        }
        if (vo.getTodoRedeemBills() > 0) {
            todos.add(todo("返款划款", vo.getTodoRedeemBills() + " 笔返款单待划款/到账", "/settlement"));
        }
        if (vo.getTodoShareConfirm() > 0) {
            todos.add(todo("T+1 份额确认", vo.getTodoShareConfirm() + " 笔订单待确认", "/ta"));
        }
        if (vo.getTodoRegister() > 0) {
            todos.add(todo("份额登记", vo.getTodoRegister() + " 笔申购待登记", "/ta"));
        }
        if (vo.getTodoDividend() > 0) {
            todos.add(todo("分红发放", vo.getTodoDividend() + " 个方案待发放", "/dividend"));
        }
        vo.setTodos(todos);
        return vo;
    }

    /**
     * 单位净值走势（默认净值最高的 10 只产品；支持全部产品或指定产品列表 + 任意起止时间区间，并按统一日期轴对齐）。
     */
    public Map<String, Object> getNavTrend(String mode, List<Long> productIds,
                                           LocalDate startDate, LocalDate endDate, Integer limit) {
        LocalDate end = endDate != null ? endDate : LocalDate.now();
        LocalDate start = startDate != null ? startDate : end.minusDays(89);
        if (start.isAfter(end)) {
            LocalDate tmp = start;
            start = end;
            end = tmp;
        }
        final LocalDate rangeStart = start;
        final LocalDate rangeEnd = end;

        boolean hasCustomIds = productIds != null && !productIds.isEmpty();
        String effectiveMode = hasCustomIds
                ? "custom"
                : (StringUtils.hasText(mode) ? mode.trim().toLowerCase() : "top10");
        int topLimit = limit != null && limit > 0 ? Math.min(limit, 50) : 10;

        List<ProductDO> allProducts = productMapper.selectList(null);
        Map<Long, List<ProductNavDO>> navsByProduct = productNavMapper.selectList(
                        new LambdaQueryWrapper<ProductNavDO>()
                                .ge(ProductNavDO::getNavDate, rangeStart)
                                .le(ProductNavDO::getNavDate, rangeEnd)
                                .orderByAsc(ProductNavDO::getProductId, ProductNavDO::getNavDate))
                .stream()
                .collect(Collectors.groupingBy(ProductNavDO::getProductId));

        List<ProductDO> selected;
        if ("custom".equals(effectiveMode)) {
            Set<Long> idSet = Set.copyOf(productIds);
            selected = allProducts.stream()
                    .filter(p -> idSet.contains(p.getId()))
                    .sorted(productNavComparator(navsByProduct))
                    .toList();
        } else if ("all".equals(effectiveMode)) {
            selected = allProducts.stream()
                    .filter(p -> !navsByProduct.getOrDefault(p.getId(), List.of()).isEmpty()
                            || isInDateRange(p.getNavDate(), rangeStart, rangeEnd))
                    .sorted(productNavComparator(navsByProduct))
                    .toList();
        } else {
            effectiveMode = "top10";
            selected = allProducts.stream()
                    .filter(p -> p.getNav() != null && p.getNav().compareTo(BigDecimal.ZERO) > 0)
                    .sorted(productNavComparator(navsByProduct))
                    .limit(topLimit)
                    .toList();
        }

        // 统一所有选中产品的 X 轴日期集合
        TreeSet<LocalDate> unifiedDateSet = new TreeSet<>();
        Map<Long, Map<LocalDate, BigDecimal>> seriesPointsMap = new HashMap<>();
        for (ProductDO product : selected) {
            Map<LocalDate, BigDecimal> dateMap = new TreeMap<>();
            List<ProductNavDO> pts = navsByProduct.getOrDefault(product.getId(), List.of());
            for (ProductNavDO pt : pts) {
                if (pt.getNavDate() != null && pt.getNav() != null) {
                    dateMap.put(pt.getNavDate(), pt.getNav());
                    unifiedDateSet.add(pt.getNavDate());
                }
            }
            if (dateMap.isEmpty() && product.getNavDate() != null && product.getNav() != null
                    && isInDateRange(product.getNavDate(), rangeStart, rangeEnd)) {
                dateMap.put(product.getNavDate(), product.getNav());
                unifiedDateSet.add(product.getNavDate());
            }
            seriesPointsMap.put(product.getId(), dateMap);
        }

        List<String> unifiedDates = unifiedDateSet.stream().map(LocalDate::toString).toList();
        List<Map<String, Object>> seriesList = new ArrayList<>();
        for (ProductDO product : selected) {
            Map<LocalDate, BigDecimal> dateMap = seriesPointsMap.getOrDefault(product.getId(), Map.of());
            List<BigDecimal> alignedNavs = new ArrayList<>(unifiedDateSet.size());
            BigDecimal firstNav = null;
            BigDecimal lastNav = null;
            for (LocalDate d : unifiedDateSet) {
                BigDecimal v = dateMap.get(d);
                alignedNavs.add(v);
                if (v != null) {
                    if (firstNav == null) {
                        firstNav = v;
                    }
                    lastNav = v;
                }
            }
            BigDecimal changePct = BigDecimal.ZERO;
            if (firstNav != null && lastNav != null && firstNav.compareTo(BigDecimal.ZERO) > 0) {
                changePct = lastNav.subtract(firstNav)
                        .multiply(BigDecimal.valueOf(100))
                        .divide(firstNav, 2, RoundingMode.HALF_UP);
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("productId", product.getId());
            item.put("productCode", product.getProductCode());
            item.put("productName", product.getShortName() == null ? product.getName() : product.getShortName());
            item.put("productType", product.getType());
            item.put("productTypeName", productTypeName(product.getType()));
            item.put("latestNav", product.getNav());
            item.put("latestNavDate", product.getNavDate() != null ? product.getNavDate().toString() : null);
            item.put("changePct", changePct);
            item.put("dates", unifiedDates);
            item.put("navs", alignedNavs);
            seriesList.add(item);
        }

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("mode", effectiveMode);
        resp.put("startDate", rangeStart.toString());
        resp.put("endDate", rangeEnd.toString());
        resp.put("dates", unifiedDates);
        resp.put("totalProductCount", allProducts.size());
        resp.put("displayedCount", seriesList.size());
        resp.put("series", seriesList);
        return resp;
    }

    /** 可选产品清单（按最新净值降序），用于净值走势指定产品查询 */
    public List<Map<String, Object>> getNavProducts() {
        List<ProductDO> all = productMapper.selectList(null);
        return all.stream()
                .sorted(Comparator
                        .comparing((ProductDO p) -> p.getNav() == null ? BigDecimal.ZERO : p.getNav(), Comparator.reverseOrder())
                        .thenComparing(p -> p.getScale() == null ? 0L : p.getScale(), Comparator.reverseOrder())
                        .thenComparing(ProductDO::getId))
                .map(p -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", p.getId());
                    m.put("productCode", p.getProductCode());
                    m.put("productName", p.getShortName() == null ? p.getName() : p.getShortName());
                    m.put("type", p.getType());
                    m.put("typeName", productTypeName(p.getType()));
                    m.put("nav", p.getNav());
                    m.put("navDate", p.getNavDate() != null ? p.getNavDate().toString() : null);
                    m.put("scale", p.getScale());
                    return m;
                })
                .toList();
    }

    /** 近 7 日申赎对比（柱状图数据，SQL 聚合） */
    public List<Map<String, Object>> getPurchaseRedeem7d() {
        LocalDate begin = LocalDate.now().minusDays(6);
        List<String> dates = new ArrayList<>();
        for (int i = 6; i >= 0; i--) {
            dates.add(LocalDate.now().minusDays(i).toString());
        }
        Map<String, OrderDayAggRow> byDate = tradeOrderMapper.aggregateByDateRange(begin).stream()
                .collect(Collectors.toMap(OrderDayAggRow::getApplyDate, Function.identity()));
        List<Long> purchase = new ArrayList<>();
        List<Long> redeem = new ArrayList<>();
        for (String date : dates) {
            OrderDayAggRow agg = byDate.get(date);
            purchase.add(agg == null || agg.getPurchase() == null ? 0L : agg.getPurchase().longValue());
            redeem.add(agg == null || agg.getRedeem() == null ? 0L : agg.getRedeem().longValue());
        }
        List<Map<String, Object>> result = new ArrayList<>();
        Map<String, Object> p = new HashMap<>();
        p.put("name", "申购");
        p.put("dates", dates);
        p.put("values", purchase);
        Map<String, Object> r = new HashMap<>();
        r.put("name", "赎回");
        r.put("dates", dates);
        r.put("values", redeem);
        result.add(p);
        result.add(r);
        return result;
    }

    /** 产品规模分布（按产品类型聚合：混合型/债券型/指数型/货币型/股票型/QDII） */
    public List<Map<String, Object>> getProductDistribution() {
        List<ProductDO> products = productMapper.selectList(null);
        record TypeAcc(int typeCode, String typeName, long scaleFen, int count) {}

        Map<Integer, TypeAcc> grouped = new LinkedHashMap<>();
        long grandTotalScale = 0L;
        for (ProductDO p : products) {
            int code = p.getType() != null ? p.getType() : -1;
            long sc = p.getScale() == null ? 0L : p.getScale();
            grandTotalScale += sc;
            TypeAcc prev = grouped.get(code);
            if (prev == null) {
                grouped.put(code, new TypeAcc(code, productTypeName(p.getType()), sc, 1));
            } else {
                grouped.put(code, new TypeAcc(code, prev.typeName(), prev.scaleFen() + sc, prev.count() + 1));
            }
        }
        final long denom = grandTotalScale;
        return grouped.values().stream()
                .sorted(Comparator
                        .comparingLong(TypeAcc::scaleFen).reversed()
                        .thenComparingInt(acc -> -acc.count())
                        .thenComparingInt(TypeAcc::typeCode))
                .map(acc -> {
                    BigDecimal sharePct = denom > 0
                            ? BigDecimal.valueOf(acc.scaleFen()).multiply(BigDecimal.valueOf(100))
                            .divide(BigDecimal.valueOf(denom), 2, RoundingMode.HALF_UP)
                            : BigDecimal.ZERO;
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("type", acc.typeCode());
                    item.put("name", acc.typeName());
                    item.put("value", acc.scaleFen());
                    item.put("productCount", acc.count());
                    item.put("sharePct", sharePct);
                    return item;
                })
                .toList();
    }

    /** 实时动态：最近订单 + 最近清算确认事件（合并按时间倒序，取前 12 条） */
    public List<Map<String, Object>> getRecentEvents() {
        record Event(String time, String text, String type) {}

        List<Event> events = new ArrayList<>();
        List<TradeOrderDO> orders = tradeOrderMapper.selectList(new LambdaQueryWrapper<TradeOrderDO>()
                .orderByDesc(TradeOrderDO::getId)
                .last("LIMIT 10"));
        for (TradeOrderDO order : orders) {
            String type = order.getBizType() == 0 ? "purchase" : "redeem";
            String action = switch (order.getStatus()) {
                case "SUBMIT" -> order.getBizType() == 0 ? "提交申购" : "提交赎回";
                case "PAID" -> "申购缴款到账";
                case "CONFIRMED" -> "份额确认";
                case "REGISTERED" -> "申购登记入账";
                case "COMPLETED" -> "赎回返款完成";
                case "CANCELLED" -> "撤单";
                default -> "状态更新";
            };
            events.add(new Event(
                    order.getCreateTime() == null ? order.getApplyDate().toString() : order.getCreateTime().toString(),
                    "%s %s %s ¥%s · %s".formatted(order.getCustomerName(),
                            order.getBizType() == 0 ? "申购" : "赎回",
                            order.getProductName(),
                            MoneyUtil.toYuanPlain(order.getAmount()),
                            action),
                    type));
        }
        List<SettlementBillDO> bills = settlementBillMapper.selectList(new LambdaQueryWrapper<SettlementBillDO>()
                .isNotNull(SettlementBillDO::getConfirmTime)
                .orderByDesc(SettlementBillDO::getConfirmTime)
                .last("LIMIT 5"));
        for (SettlementBillDO bill : bills) {
            String action = "ARRIVED".equals(bill.getStatus()) ? "缴款确认到账"
                    : "TRANSFERRED".equals(bill.getStatus()) ? "返款已划出" : "返款到账完成";
            events.add(new Event(
                    bill.getConfirmTime().toString(),
                    "%s %s ¥%s · %s".formatted(bill.getCustomerName(),
                            bill.getBizType() == 0 ? "缴款单" : "返款单",
                            MoneyUtil.toYuanPlain(bill.getAmount()),
                            action),
                    "settle"));
        }
        return events.stream()
                .sorted((a, b) -> b.time().compareTo(a.time()))
                .limit(12)
                .map(e -> {
                    Map<String, Object> item = new HashMap<>();
                    item.put("time", e.time());
                    item.put("text", e.text());
                    item.put("type", e.type());
                    return item;
                })
                .toList();
    }

    private Comparator<ProductDO> productNavComparator(Map<Long, List<ProductNavDO>> navsByProduct) {
        return Comparator
                .comparing((ProductDO p) -> p.getNav() == null ? BigDecimal.ZERO : p.getNav(), Comparator.reverseOrder())
                .thenComparingInt((ProductDO p) -> -navsByProduct.getOrDefault(p.getId(), List.of()).size())
                .thenComparing((ProductDO p) -> p.getScale() == null ? 0L : p.getScale(), Comparator.reverseOrder())
                .thenComparing(ProductDO::getId);
    }

    private boolean isInDateRange(LocalDate d, LocalDate start, LocalDate end) {
        return d != null && !d.isBefore(start) && !d.isAfter(end);
    }

    private String productTypeName(Integer type) {
        if (type == null) {
            return "其他";
        }
        return switch (type) {
            case 0 -> "股票型";
            case 1 -> "债券型";
            case 2 -> "混合型";
            case 3 -> "货币型";
            case 4 -> "指数型";
            case 5 -> "QDII";
            default -> "其他";
        };
    }

    private DashboardSummaryRespVO.TodoItem todo(String title, String desc, String target) {
        DashboardSummaryRespVO.TodoItem item = new DashboardSummaryRespVO.TodoItem();
        item.setTitle(title);
        item.setDesc(desc);
        item.setTarget(target);
        return item;
    }
}
