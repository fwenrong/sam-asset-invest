package com.sam.invest.ta.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.PageParam;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.holding.dal.dataobject.HoldingDO;
import com.sam.invest.holding.service.HoldingService;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.settlement.service.SettlementService;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.ta.dal.dataobject.ShareLedgerEntryDO;
import com.sam.invest.ta.dal.dataobject.TaConfirmAggRow;
import com.sam.invest.ta.dal.dataobject.TaConfirmDO;
import com.sam.invest.ta.dal.mysql.ShareLedgerEntryMapper;
import com.sam.invest.ta.dal.mysql.TaConfirmMapper;
import com.sam.invest.ta.enums.ErrorCodeConstants;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.enums.OrderActionEnum;
import com.sam.invest.trade.enums.OrderStatusEnum;
import com.sam.invest.trade.service.FeeCalculator;
import com.sam.invest.trade.service.TradeOrderService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * TA 确认与登记实现（千万级并发与事务隔离加固版）。
 *
 * <p>关键修复与并发模型：
 * <ul>
 *   <li>显式使用 {@code PROPAGATION_REQUIRES_NEW} 的 {@link TransactionTemplate} 执行单笔确认与登记，
 *       彻底消除 {@code batchConfirm} 同类自调用绕过 Spring {@code @Transactional} 代理导致
 *       「{@code SELECT ... FOR UPDATE} 失效 + 异常不回滚」的严重缺陷；</li>
 *   <li>批量确认采用游标分页（{@code id > afterId LIMIT 500}）分块扫描，内存恒定 O(500)；</li>
 *   <li>日终核对下推 SQL 差量比对、今日汇总使用 {@code aggregateByDate} SQL 聚合，彻底消除全表 OOM。</li>
 * </ul>
 */
@Slf4j
@Service
public class TaServiceImpl implements TaService {

    private static final int SHARES_SCALE = 2;
    private static final int BATCH_SCAN_SIZE = 500;
    private static final int BIZ_TYPE_PURCHASE = 0;
    private static final int BIZ_TYPE_REDEEM = 1;
    private static final int BIZ_TYPE_REINVEST = 2;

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
    private final TradeCalendarService tradeCalendarService;
    private final TransactionTemplate requiresNewTx;

    public TaServiceImpl(TaConfirmMapper confirmMapper,
                         ShareLedgerEntryMapper ledgerMapper,
                         TradeOrderService tradeOrderService,
                         ProductService productService,
                         HoldingService holdingService,
                         SettlementService settlementService,
                         FeeCalculator feeCalculator,
                         SerialService serialService,
                         TradeCalendarService tradeCalendarService,
                         PlatformTransactionManager transactionManager) {
        this.confirmMapper = confirmMapper;
        this.ledgerMapper = ledgerMapper;
        this.tradeOrderService = tradeOrderService;
        this.productService = productService;
        this.holdingService = holdingService;
        this.settlementService = settlementService;
        this.feeCalculator = feeCalculator;
        this.serialService = serialService;
        this.tradeCalendarService = tradeCalendarService;
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.requiresNewTx = template;
    }

    @Override
    public TaConfirmDO confirmOrder(Long orderId, String operator) {
        return requiresNewTx.execute(status -> confirmOrderInTx(orderId, operator));
    }

    private TaConfirmDO confirmOrderInTx(Long orderId, String operator) {
        TradeOrderDO order = tradeOrderService.getValidOrder(orderId);
        boolean purchase = order.getBizType() == BIZ_TYPE_PURCHASE;
        // 前置校验状态，避免非法状态消耗单号或获取行锁
        String expectedStatus = purchase ? OrderStatusEnum.PAID.name() : OrderStatusEnum.SUBMIT.name();
        if (!expectedStatus.equals(order.getStatus())) {
            throw ErrorCodeConstants.ORDER_NOT_CONFIRMABLE.exception();
        }
        ProductDO product = productService.getValidProduct(order.getProductId());
        if (product.getStatus() != null && product.getStatus() == 2) {
            throw new ServiceException(400, "该产品清算中，禁止确认");
        }
        if (product.getNav() == null || product.getNav().compareTo(BigDecimal.ZERO) <= 0) {
            throw ErrorCodeConstants.PRODUCT_NAV_MISSING.exception();
        }
        BigDecimal nav = product.getNav();

        TaConfirmDO confirm = new TaConfirmDO();
        confirm.setOrderId(order.getId());
        confirm.setOrderNo(order.getOrderNo());
        confirm.setBizType(purchase ? 0 : 1);
        confirm.setCustomerId(order.getCustomerId());
        confirm.setCustomerName(order.getCustomerName());
        confirm.setProductId(order.getProductId());
        confirm.setProductCode(order.getProductCode());
        confirm.setProductName(order.getProductName());
        confirm.setConfirmDate(bizTradingDate());
        confirm.setNav(nav);
        confirm.setStatus(0);

        if (purchase) {
            FeeCalculator.PurchaseBreakdown breakdown =
                    feeCalculator.calcPurchase(order.getAmount(), product.getFeePurchase());
            BigDecimal shares = MoneyUtil.toYuan(breakdown.netAmount())
                    .divide(nav, SHARES_SCALE, RoundingMode.HALF_UP);
            tradeOrderService.advanceStatus(orderId, OrderActionEnum.SHARE_CONFIRM, operator, "TA 份额确认");
            confirm.setConfirmNo(nextConfirmNo());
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
            String confirmNo = nextConfirmNo();
            confirm.setConfirmNo(confirmNo);
            confirm.setConfirmShares(redeemShares);
            confirm.setConfirmAmount(breakdown.payout());
            confirm.setFee(breakdown.fee());

            BigDecimal afterShares = locked.getShares().subtract(redeemShares);
            applyLedger(order.getCustomerId(), order.getProductId(), order.getProductCode(),
                    LEDGER_REDEEM, redeemShares.negate(), nav, order.getAmount(),
                    confirmNo, afterShares);
            long costDeduct = calcProportionalCostDeduct(locked, redeemShares);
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
    public TaConfirmDO registerPurchase(Long orderId, String operator) {
        return requiresNewTx.execute(status -> registerPurchaseInTx(orderId, operator));
    }

    private TaConfirmDO registerPurchaseInTx(Long orderId, String operator) {
        TradeOrderDO order = tradeOrderService.getValidOrder(orderId);
        TaConfirmDO confirm = confirmMapper.selectByOrderId(orderId);
        if (confirm == null) {
            throw ErrorCodeConstants.ORDER_NOT_CONFIRMABLE.exception();
        }
        // 行锁先行（与赎回路径同序：持仓行 → 订单行，避免死锁环）
        HoldingDO locked = holdingService.lockOrCreateHolding(order.getCustomerId(), order.getProductId());
        tradeOrderService.advanceStatus(orderId, OrderActionEnum.REGISTER, operator, "TA 份额登记");
        BigDecimal afterShares = locked.getShares().add(confirm.getConfirmShares());
        applyLedger(order.getCustomerId(), order.getProductId(), order.getProductCode(),
                LEDGER_PURCHASE, confirm.getConfirmShares(), confirm.getNav(),
                confirm.getConfirmAmount(), confirm.getConfirmNo(), afterShares);
        holdingService.applyDelta(locked, confirm.getConfirmShares(), confirm.getConfirmAmount());
        return confirm;
    }

    /**
     * T+1 批量确认登记（游标分块扫描 + 单笔独立新事务，防止千万级 OOM 与事务级联回滚）。
     */
    @Override
    public Map<String, Integer> batchConfirm(String operator) {
        int confirmedPurchase = 0;
        int confirmedRedeem = 0;
        int registeredRecovered = 0;
        int failed = 0;

        // 1. 已缴款申购：确认 + 登记（各自独立事务，便于单步失败后由恢复扫描续跑）
        long afterId = 0L;
        while (true) {
            List<TradeOrderDO> batch = tradeOrderService.findOrdersByStatusAfterId(
                    OrderStatusEnum.PAID, BIZ_TYPE_PURCHASE, afterId, BATCH_SCAN_SIZE);
            if (batch.isEmpty()) {
                break;
            }
            for (TradeOrderDO order : batch) {
                try {
                    confirmOrder(order.getId(), operator);
                    registerPurchase(order.getId(), operator);
                    confirmedPurchase++;
                } catch (Exception ex) {
                    failed++;
                    log.warn("[batchConfirm] purchase orderId={} failed: {}", order.getId(), ex.getMessage());
                }
            }
            afterId = batch.get(batch.size() - 1).getId();
        }

        // 2. 恢复扫描：已确认未登记（上轮登记失败的订单），仅登记
        afterId = 0L;
        while (true) {
            List<TradeOrderDO> batch = tradeOrderService.findOrdersByStatusAfterId(
                    OrderStatusEnum.CONFIRMED, BIZ_TYPE_PURCHASE, afterId, BATCH_SCAN_SIZE);
            if (batch.isEmpty()) {
                break;
            }
            for (TradeOrderDO order : batch) {
                try {
                    registerPurchase(order.getId(), operator);
                    registeredRecovered++;
                } catch (Exception ex) {
                    failed++;
                    log.warn("[batchConfirm] recover register orderId={} failed: {}", order.getId(), ex.getMessage());
                }
            }
            afterId = batch.get(batch.size() - 1).getId();
        }

        // 3. 待确认赎回：确认（行锁校验扣减 + 生成返款单）
        afterId = 0L;
        while (true) {
            List<TradeOrderDO> batch = tradeOrderService.findOrdersByStatusAfterId(
                    OrderStatusEnum.SUBMIT, BIZ_TYPE_REDEEM, afterId, BATCH_SCAN_SIZE);
            if (batch.isEmpty()) {
                break;
            }
            for (TradeOrderDO order : batch) {
                try {
                    confirmOrder(order.getId(), operator);
                    confirmedRedeem++;
                } catch (Exception ex) {
                    failed++;
                    log.warn("[batchConfirm] redeem orderId={} failed: {}", order.getId(), ex.getMessage());
                }
            }
            afterId = batch.get(batch.size() - 1).getId();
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
        // 下推 SQL 侧直接进行台账聚合与持仓差量比对，千万级持仓零差异时仅返回 0 行
        return holdingService.findHoldingLedgerDiffs();
    }

    @Override
    public String reinvestForDividend(Long planId, String planNo, Long customerId, String customerName,
                                      Long productId, Long reinvestAmount, BigDecimal reinvestNav, String operator) {
        return requiresNewTx.execute(status -> {
            ProductDO product = productService.getValidProduct(productId);
            HoldingDO locked = holdingService.lockOrCreateHolding(customerId, productId);
            BigDecimal shares = MoneyUtil.toYuan(reinvestAmount).divide(reinvestNav, SHARES_SCALE, RoundingMode.HALF_UP);

            String confirmNo = nextConfirmNo();
            TaConfirmDO confirm = new TaConfirmDO();
            confirm.setConfirmNo(confirmNo);
            confirm.setOrderId(planId);
            confirm.setOrderNo(planNo);
            confirm.setBizType(BIZ_TYPE_REINVEST);
            confirm.setCustomerId(customerId);
            confirm.setCustomerName(customerName);
            confirm.setProductId(productId);
            confirm.setProductCode(product.getProductCode());
            confirm.setProductName(product.getName());
            confirm.setConfirmDate(bizTradingDate());
            confirm.setNav(reinvestNav);
            confirm.setConfirmShares(shares);
            confirm.setConfirmAmount(reinvestAmount);
            confirm.setFee(0L);
            confirm.setStatus(0);
            confirmMapper.insert(confirm);

            BigDecimal afterShares = locked.getShares().add(shares);
            applyLedger(customerId, productId, product.getProductCode(),
                    LEDGER_REINVEST, shares, reinvestNav, reinvestAmount, confirmNo, afterShares);
            holdingService.applyDelta(locked, shares, 0L);
            return confirmNo;
        });
    }

    @Override
    public PageResult<TaConfirmDO> getConfirmPage(Long customerId, Long productId, int pageNo, int pageSize) {
        Page<TaConfirmDO> page = confirmMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<TaConfirmDO>()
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
        TaConfirmAggRow agg = confirmMapper.aggregateByDate(bizTradingDate());
        Map<String, Object> summary = new HashMap<>();
        summary.put("count", agg != null && agg.getCnt() != null ? agg.getCnt() : 0L);
        summary.put("shares", agg != null && agg.getShares() != null ? agg.getShares() : BigDecimal.ZERO);
        summary.put("amount", agg != null && agg.getAmount() != null ? agg.getAmount() : 0L);
        summary.put("fee", agg != null && agg.getFee() != null ? agg.getFee() : 0L);
        return summary;
    }

    /** 按赎回份额占总持仓比例结转成本（全额赎回结转全部剩余成本，避免按市值扣成本导致成本失真） */
    private long calcProportionalCostDeduct(HoldingDO locked, BigDecimal redeemShares) {
        long currentCost = locked.getCostAmount() == null ? 0L : Math.max(0L, locked.getCostAmount());
        if (currentCost == 0L || locked.getShares().compareTo(BigDecimal.ZERO) <= 0) {
            return 0L;
        }
        if (locked.getShares().compareTo(redeemShares) <= 0) {
            return currentCost;
        }
        long proportional = BigDecimal.valueOf(currentCost)
                .multiply(redeemShares)
                .divide(locked.getShares(), 0, RoundingMode.HALF_UP)
                .longValue();
        return Math.max(0L, Math.min(currentCost, proportional));
    }

    private void applyLedger(Long customerId, Long productId, String productCode, int ledgerBizType,
                             BigDecimal changeShares, BigDecimal nav, Long amount,
                             String confirmNo, BigDecimal afterShares) {
        ShareLedgerEntryDO entry = new ShareLedgerEntryDO();
        entry.setCustomerId(customerId);
        entry.setProductId(productId);
        entry.setProductCode(productCode);
        entry.setBizType(ledgerBizType);
        entry.setConfirmNo(confirmNo);
        entry.setBizDate(bizTradingDate());
        entry.setChangeShares(changeShares);
        entry.setNav(nav);
        entry.setAmount(amount);
        entry.setAfterShares(afterShares);
        ledgerMapper.insert(entry);
    }

    /** 确认与台账归属交易日：开市日取当日，非交易日顺延至下一开市日 */
    private LocalDate bizTradingDate() {
        return tradeCalendarService.nextOrSameTradingDay(LocalDate.now());
    }

    private String nextConfirmNo() {
        return "TA" + serialService.nextFormatted(serialService.dateKey("TA"), 8);
    }

    private void updateOrderConfirmInfo(Long orderId, BigDecimal shares, BigDecimal nav, Long fee) {
        tradeOrderService.updateConfirmInfo(orderId, shares, nav, fee);
    }

    private void updateOrderAmountForPayout(Long orderId, Long payout) {
        tradeOrderService.updateOrderAmount(orderId, payout);
    }
}
