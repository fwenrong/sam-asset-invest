package com.sam.invest.dashboard.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.dashboard.vo.DashboardSummaryRespVO;
import com.sam.invest.trade.dal.dataobject.OrderDayAggRow;
import com.sam.invest.dividend.dal.dataobject.DividendPlanDO;
import com.sam.invest.dividend.dal.mysql.DividendPlanMapper;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.dal.dataobject.ProductNavDO;
import com.sam.invest.product.dal.mysql.ProductMapper;
import com.sam.invest.product.dal.mysql.ProductNavMapper;
import com.sam.invest.settlement.dal.dataobject.BillAggRow;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.dal.mysql.SettlementBillMapper;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.dal.mysql.TradeOrderMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 工作台聚合：数据量在机构运营规模内，直接内存聚合；
 * 数据量增长后的演进方向：各模块提供只读聚合查询 / 宽表 / 数仓。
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

        // 申赎金额走 SQL 聚合（百万级/日订单不加载明细到内存，遵循约定 7）
        OrderDayAggRow todayAgg = tradeOrderMapper.aggregateByDate(today);
        long todayPurchase = todayAgg == null || todayAgg.getPurchase() == null ? 0L : todayAgg.getPurchase().longValue();
        long todayRedeem = todayAgg == null || todayAgg.getRedeem() == null ? 0L : todayAgg.getRedeem().longValue();

        // 待办：清算单据改用 SQL GROUP BY 聚合，避免千万级下全表加载 OOM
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

    /** 各产品净值走势（单次批量查询 + 按产品内存分组，消除 N+1） */
    public List<Map<String, Object>> getNavTrend() {
        List<ProductDO> products = productMapper.selectList(null);
        if (products.isEmpty()) {
            return List.of();
        }
        LocalDate since = LocalDate.now().minusDays(90);
        Map<Long, List<ProductNavDO>> navsByProduct = productNavMapper.selectList(
                        new LambdaQueryWrapper<ProductNavDO>()
                                .ge(ProductNavDO::getNavDate, since)
                                .orderByAsc(ProductNavDO::getProductId, ProductNavDO::getNavDate))
                .stream()
                .collect(Collectors.groupingBy(ProductNavDO::getProductId));

        List<Map<String, Object>> result = new ArrayList<>();
        for (ProductDO product : products) {
            List<ProductNavDO> navs = navsByProduct.getOrDefault(product.getId(), List.of());
            Map<String, Object> series = new HashMap<>();
            series.put("productCode", product.getProductCode());
            series.put("productName", product.getShortName() == null ? product.getName() : product.getShortName());
            series.put("dates", navs.stream().map(n -> n.getNavDate().toString()).toList());
            series.put("navs", navs.stream().map(ProductNavDO::getNav).toList());
            result.add(series);
        }
        return result;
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

    /** 产品规模分布（环图数据） */
    public List<Map<String, Object>> getProductDistribution() {
        List<ProductDO> products = productMapper.selectList(null);
        return products.stream().map(p -> {
            Map<String, Object> item = new HashMap<>();
            item.put("name", p.getShortName() == null ? p.getName() : p.getShortName());
            item.put("value", p.getScale());
            return item;
        }).toList();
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

    private DashboardSummaryRespVO.TodoItem todo(String title, String desc, String target) {
        DashboardSummaryRespVO.TodoItem item = new DashboardSummaryRespVO.TodoItem();
        item.setTitle(title);
        item.setDesc(desc);
        item.setTarget(target);
        return item;
    }
}
