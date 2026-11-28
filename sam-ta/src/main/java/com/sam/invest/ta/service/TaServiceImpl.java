package com.sam.invest.ta.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.pojo.PageParam;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.holding.dal.dataobject.HoldingDO;
import com.sam.invest.holding.service.HoldingService;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.settlement.service.SettlementService;
import com.sam.invest.ta.dal.dataobject.LedgerAggRow;
import com.sam.invest.ta.dal.dataobject.ShareLedgerEntryDO;
import com.sam.invest.ta.dal.dataobject.TaConfirmDO;
import com.sam.invest.ta.dal.mysql.ShareLedgerEntryMapper;
import com.sam.invest.ta.dal.mysql.TaConfirmMapper;
import com.sam.invest.ta.enums.ErrorCodeConstants;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.enums.OrderActionEnum;
import com.sam.invest.trade.enums.OrderStatusEnum;
import com.sam.invest.trade.service.FeeCalculator;
import com.sam.invest.trade.service.TradeOrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * TA 确认与登记实现（并发加固版）。
 *
 * <p>并发模型：
 * <ul>
 *   <li>涉及持仓的路径（赎回确认 / 申购登记 / 红利再投）一律先
 *       {@code SELECT ... FOR UPDATE} 行锁持仓，使「余额校验 → 台账 afterShares → 扣减/加持仓」
 *       成为原子操作，杜绝并发超额赎回与丢失更新；锁序恒为 持仓行 → 订单行，无死锁环。</li>
 *   <li>批量确认<b>不包整体事务</b>：每笔订单独立事务，单笔失败只影响自身
 *       （整体事务下内层异常会标记 rollback-only，即便捕获，提交时仍抛 UnexpectedRollbackException）。</li>
 *   <li>单号走号段服务（{@link SerialService}），多实例全局唯一。</li>
 * </ul>
 *
 * <p>金额口径：金额一律 Long"分"；与净值/费率混算时以元（scale 2、HALF_UP）为中间量。
 * 申购外扣法 fee = amount × r / (1 + r)；赎回 fee = amount × r，返款 = 金额 - 费用。
 * 确认净值 = 产品最新净值。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TaServiceImpl implements TaService {

    private static final int SHARES_SCALE = 2;
    private static final int BIZ_TYPE_PURCHASE = 0;
    private static final int BIZ_TYPE_REDEEM = 1;
    private static final int BIZ_TYPE_REINVEST = 2;

    /** 台账业务类型（与 share_ledger_entry.biz_type 对应） */
    private static final int LEDGER_PURCHASE = 0;
    private static final int LEDGER_REDEEM = 1;
    private static final int LEDGER_REINVEST = 2;

    private final TaConfirmMapper confirmMapper;
    private final ShareLedgerEntryMapper ledgerMapper;
    private final TradeOrderService tradeOrderService;
    private final ProductService productService;
    private final HoldingService holdingService;
    private final SettlementService settlementService;
    private final FeeCalculator feeCalculator;
    private final SerialService serialService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TaConfirmDO confirmOrder(Long orderId, String operator) {
        TradeOrderDO order = tradeOrderService.getValidOrder(orderId);
        boolean purchase = order.getBizType() == BIZ_TYPE_PURCHASE;
        ProductDO product = productService.getValidProduct(order.getProductId());
        if (product.getNav() == null || product.getNav().compareTo(BigDecimal.ZERO) <= 0) {
            throw ErrorCodeConstants.PRODUCT_NAV_MISSING.exception();
        }
        BigDecimal nav = product.getNav();

        TaConfirmDO confirm = new TaConfirmDO();
        confirm.setConfirmNo(nextConfirmNo());
        confirm.setOrderId(order.getId());
        confirm.setOrderNo(order.getOrderNo());
        confirm.setBizType(purchase ? 0 : 1);
        confirm.setCustomerId(order.getCustomerId());
        confirm.setCustomerName(order.getCustomerName());
        confirm.setProductId(order.getProductId());
        confirm.setProductCode(order.getProductCode());
        confirm.setProductName(order.getProductName());
        confirm.setConfirmDate(LocalDate.now());
        confirm.setNav(nav);
        confirm.setStatus(0);

        if (purchase) {
            // 外扣法：fee = amount × r / (1 + r)，份额 = 净申购金额 / 净值
            FeeCalculator.PurchaseBreakdown breakdown =
                    feeCalculator.calcPurchase(order.getAmount(), product.getFeePurchase());
            BigDecimal shares = MoneyUtil.toYuan(breakdown.netAmount())
                    .divide(nav, SHARES_SCALE, RoundingMode.HALF_UP);
            tradeOrderService.advanceStatus(orderId, OrderActionEnum.SHARE_CONFIRM, operator, "TA 份额确认");
            confirm.setConfirmShares(shares);
            confirm.setConfirmAmount(order.getAmount());
            confirm.setFee(breakdown.fee());
            updateOrderConfirmInfo(orderId, shares, nav, breakdown.fee());
        } else {
            // 行锁串行化：同一客户×产品的并发赎回在持仓行上排队，余额校验与扣减原子
            HoldingDO locked = holdingService.lockOrCreateHolding(order.getCustomerId(), order.getProductId());
            BigDecimal redeemShares = MoneyUtil.toYuan(order.getAmount())
                    .divide(nav, SHARES_SCALE, RoundingMode.HALF_UP);
            if (locked.getShares().compareTo(redeemShares) < 0) {
                throw ErrorCodeConstants.HOLDING_INSUFFICIENT.exception();
            }
            FeeCalculator.RedeemBreakdown breakdown =
                    feeCalculator.calcRedeem(order.getAmount(), product.getFeeRedeem());
            tradeOrderService.advanceStatus(orderId, OrderActionEnum.SHARE_CONFIRM, operator, "TA 份额确认");
            confirm.setConfirmShares(redeemShares);
            confirm.setConfirmAmount(breakdown.payout());
            confirm.setFee(breakdown.fee());
            // 台账分录（afterShares 基于行锁内余额，保证台账逐笔连续）+ 扣减持仓 + 生成返款单
            BigDecimal afterShares = locked.getShares().subtract(redeemShares);
            applyLedger(order.getCustomerId(), order.getProductId(), order.getProductCode(),
                    LEDGER_REDEEM, redeemShares.negate(), nav, order.getAmount(),
                    confirm.getConfirmNo(), afterShares);
            Long costDeduct = Math.max(0L, Math.min(locked.getCostAmount(), breakdown.payout()));
            holdingService.applyDelta(locked, redeemShares.negate(), -costDeduct);
            updateOrderConfirmInfo(orderId, redeemShares, nav, breakdown.fee());
            // 返款单金额 = 净返款额
            updateOrderAmountForPayout(orderId, breakdown.payout());
            settlementService.createRedeemBill(orderId, null);
        }
        confirmMapper.insert(confirm);
        return confirm;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TaConfirmDO registerPurchase(Long orderId, String operator) {
        TradeOrderDO order = tradeOrderService.getValidOrder(orderId);
        TaConfirmDO confirm = confirmMapper.selectByOrderId(orderId);
        if (confirm == null) {
            throw ErrorCodeConstants.ORDER_NOT_CONFIRMABLE.exception();
        }
        // 行锁先行（与赎回路径同序：持仓行 → 订单行，避免死锁环）
        HoldingDO locked = holdingService.lockOrCreateHolding(order.getCustomerId(), order.getProductId());
        // 订单 CONFIRMED → REGISTERED
        tradeOrderService.advanceStatus(orderId, OrderActionEnum.REGISTER, operator, "TA 份额登记");
        BigDecimal afterShares = locked.getShares().add(confirm.getConfirmShares());
        applyLedger(order.getCustomerId(), order.getProductId(), order.getProductCode(),
                LEDGER_PURCHASE, confirm.getConfirmShares(), confirm.getNav(),
                confirm.getConfirmAmount(), confirm.getConfirmNo(), afterShares);
        holdingService.applyDelta(locked, confirm.getConfirmShares(), confirm.getConfirmAmount());
        return confirm;
    }

    /**
     * T+1 批量确认登记。
     *
     * <p>注意：本方法<b>不开启整体事务</b>——每笔订单在 confirmOrder/registerPurchase
     * 自身的独立事务中处理，单笔失败被隔离（整体事务下内层异常会标记 rollback-only，
     * 即便捕获，提交时仍抛 UnexpectedRollbackException 导致全部回滚）。
     */
    @Override
    public Map<String, Integer> batchConfirm(String operator) {
        int confirmedPurchase = 0;
        int confirmedRedeem = 0;
        int registeredRecovered = 0;
        int failed = 0;
        // 1. 已缴款申购：确认 + 登记一体
        for (TradeOrderDO order : tradeOrderService.findOrdersByStatus(OrderStatusEnum.PAID, BIZ_TYPE_PURCHASE)) {
            try {
                confirmOrder(order.getId(), operator);
                registerPurchase(order.getId(), operator);
                confirmedPurchase++;
            } catch (Exception ex) {
                failed++;
                log.warn("[batchConfirm] purchase orderId={} failed: {}", order.getId(), ex.getMessage());
            }
        }
        // 2. 恢复扫描：已确认未登记（上轮登记失败的订单），仅登记
        for (TradeOrderDO order : tradeOrderService.findOrdersByStatus(OrderStatusEnum.CONFIRMED, BIZ_TYPE_PURCHASE)) {
            try {
                registerPurchase(order.getId(), operator);
                registeredRecovered++;
            } catch (Exception ex) {
                failed++;
                log.warn("[batchConfirm] recover register orderId={} failed: {}", order.getId(), ex.getMessage());
            }
        }
        // 3. 待确认赎回：确认（行锁校验扣减 + 生成返款单）
        for (TradeOrderDO order : tradeOrderService.findOrdersByStatus(OrderStatusEnum.SUBMIT, BIZ_TYPE_REDEEM)) {
            try {
                confirmOrder(order.getId(), operator);
                confirmedRedeem++;
            } catch (Exception ex) {
                failed++;
                log.warn("[batchConfirm] redeem orderId={} failed: {}", order.getId(), ex.getMessage());
            }
        }
        Map<String, Integer> summary = new HashMap<>();
        summary.put("confirmedPurchase", confirmedPurchase);
        summary.put("confirmedRedeem", confirmedRedeem);
        summary.put("registeredRecovered", registeredRecovered);
        summary.put("failed", failed);
        return summary;
    }

    @Override
    public List<Map<String, Object>> dailyCheck() {
        // 聚合 SQL 重算台账余额（百万级分录不加载明细），与 holding 表双向比对
        List<LedgerAggRow> aggs = ledgerMapper.aggregateShares();
        Map<String, BigDecimal> recalculated = new HashMap<>();
        for (LedgerAggRow agg : aggs) {
            recalculated.put(agg.getCustomerId() + ":" + agg.getProductId(), agg.getTotalShares());
        }
        List<Map<String, Object>> result = new ArrayList<>();
        Map<String, HoldingDO> holdings = new HashMap<>();
        for (HoldingDO holding : holdingService.getAllHoldings()) {
            holdings.put(holding.getCustomerId() + ":" + holding.getProductId(), holding);
        }
        // 台账有、持仓不一致
        for (Map.Entry<String, BigDecimal> e : recalculated.entrySet()) {
            HoldingDO holding = holdings.get(e.getKey());
            BigDecimal holdingShares = holding == null ? BigDecimal.ZERO : holding.getShares();
            if (holdingShares.compareTo(e.getValue()) != 0) {
                result.add(diffOf(e.getKey(), e.getValue(), holdingShares));
            }
        }
        // 持仓有余额、台账无分录
        for (Map.Entry<String, HoldingDO> e : holdings.entrySet()) {
            if (!recalculated.containsKey(e.getKey())
                    && e.getValue().getShares().compareTo(BigDecimal.ZERO) != 0) {
                result.add(diffOf(e.getKey(), BigDecimal.ZERO, e.getValue().getShares()));
            }
        }
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String reinvestForDividend(Long planId, String planNo, Long customerId, String customerName,
                                      Long productId, Long reinvestAmount, BigDecimal reinvestNav, String operator) {
        ProductDO product = productService.getValidProduct(productId);
        // 行锁串行化，防止并发发放翻倍
        HoldingDO locked = holdingService.lockOrCreateHolding(customerId, productId);
        BigDecimal shares = MoneyUtil.toYuan(reinvestAmount).divide(reinvestNav, SHARES_SCALE, RoundingMode.HALF_UP);

        TaConfirmDO confirm = new TaConfirmDO();
        confirm.setConfirmNo(nextConfirmNo());
        confirm.setBizType(BIZ_TYPE_REINVEST);
        confirm.setCustomerId(customerId);
        confirm.setCustomerName(customerName);
        confirm.setProductId(productId);
        confirm.setProductCode(product.getProductCode());
        confirm.setProductName(product.getName());
        confirm.setConfirmDate(LocalDate.now());
        confirm.setNav(reinvestNav);
        confirm.setConfirmShares(shares);
        confirm.setConfirmAmount(reinvestAmount);
        confirm.setFee(0L);
        confirm.setStatus(0);
        confirmMapper.insert(confirm);

        BigDecimal afterShares = locked.getShares().add(shares);
        applyLedger(customerId, productId, product.getProductCode(),
                LEDGER_REINVEST, shares, reinvestNav, reinvestAmount, confirm.getConfirmNo(), afterShares);
        holdingService.applyDelta(locked, shares, 0L);
        return confirm.getConfirmNo();
    }

    @Override
    public PageResult<TaConfirmDO> getConfirmPage(Long customerId, Long productId, int pageNo, int pageSize) {
        Page<TaConfirmDO> page = confirmMapper.selectPage(new Page<>(pageNo, pageSize),
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<TaConfirmDO>()
                        .eq(customerId != null, TaConfirmDO::getCustomerId, customerId)
                        .eq(productId != null, TaConfirmDO::getProductId, productId)
                        .orderByDesc(TaConfirmDO::getId));
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    public PageResult<ShareLedgerEntryDO> getLedgerPage(PageParam pageParam, Integer bizType) {
        Page<ShareLedgerEntryDO> page = ledgerMapper.selectPage(pageParam, bizType);
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    public Map<String, Object> getTodaySummary() {
        LocalDate today = LocalDate.now();
        List<TaConfirmDO> confirms = confirmMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<TaConfirmDO>()
                        .eq(TaConfirmDO::getConfirmDate, today));
        Map<String, Object> summary = new HashMap<>();
        summary.put("count", confirms.size());
        BigDecimal shares = confirms.stream().map(TaConfirmDO::getConfirmShares).reduce(BigDecimal.ZERO, BigDecimal::add);
        long amount = confirms.stream().mapToLong(c -> c.getConfirmAmount() == null ? 0L : c.getConfirmAmount()).sum();
        long fee = confirms.stream().mapToLong(c -> c.getFee() == null ? 0L : c.getFee()).sum();
        summary.put("shares", shares);
        summary.put("amount", amount);
        summary.put("fee", fee);
        return summary;
    }

    /** 写台账分录（金额单位：分）；afterShares 必须由调用方在行锁内计算，保证台账逐笔连续 */
    private void applyLedger(Long customerId, Long productId, String productCode, int ledgerBizType,
                             BigDecimal changeShares, BigDecimal nav, Long amount,
                             String confirmNo, BigDecimal afterShares) {
        ShareLedgerEntryDO entry = new ShareLedgerEntryDO();
        entry.setCustomerId(customerId);
        entry.setProductId(productId);
        entry.setProductCode(productCode);
        entry.setBizType(ledgerBizType);
        entry.setConfirmNo(confirmNo);
        entry.setBizDate(LocalDate.now());
        entry.setChangeShares(changeShares);
        entry.setNav(nav);
        entry.setAmount(amount);
        entry.setAfterShares(afterShares);
        ledgerMapper.insert(entry);
    }

    private String nextConfirmNo() {
        return "TA" + serialService.nextFormatted(serialService.dateKey("TA"), 4);
    }

    private Map<String, Object> diffOf(String key, BigDecimal ledgerShares, BigDecimal holdingShares) {
        String[] parts = key.split(":");
        Map<String, Object> diff = new HashMap<>();
        diff.put("customerId", Long.parseLong(parts[0]));
        diff.put("productId", Long.parseLong(parts[1]));
        diff.put("ledgerShares", ledgerShares);
        diff.put("holdingShares", holdingShares);
        return diff;
    }

    private void updateOrderConfirmInfo(Long orderId, BigDecimal shares, BigDecimal nav, Long fee) {
        tradeOrderService.updateConfirmInfo(orderId, shares, nav, fee);
    }

    private void updateOrderAmountForPayout(Long orderId, Long payout) {
        tradeOrderService.updateOrderAmount(orderId, payout);
    }
}
