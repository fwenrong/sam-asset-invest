package com.sam.invest.ta.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.lock.DistributedLock;
import com.sam.invest.common.pojo.PageParam;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.holding.dal.dataobject.HoldingDO;
import com.sam.invest.holding.service.HoldingService;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.service.FeeRateMatch;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.settlement.service.SettlementService;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.ta.dal.dataobject.ShareLedgerEntryDO;
import com.sam.invest.ta.dal.dataobject.TaConfirmAggRow;
import com.sam.invest.ta.dal.dataobject.TaConfirmDO;
import com.sam.invest.ta.dal.mysql.ShareLedgerEntryMapper;
import com.sam.invest.ta.dal.mysql.TaConfirmMapper;
import com.sam.invest.ta.enums.ErrorCodeConstants;
import com.sam.invest.trade.dal.dataobject.FundSwitchOrderDO;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.enums.OrderActionEnum;
import com.sam.invest.trade.enums.OrderStatusEnum;
import com.sam.invest.trade.service.FeeCalculator;
import com.sam.invest.trade.service.FundSwitchService;
import com.sam.invest.trade.service.TradeOrderService;
import com.sam.invest.trade.service.port.TradeHoldingPort;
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
    private static final int BIZ_TYPE_SWITCH_OUT = 4;
    private static final int BIZ_TYPE_SWITCH_IN = 5;

    private static final int LEDGER_PURCHASE = 0;
    private static final int LEDGER_REDEEM = 1;
    private static final int LEDGER_REINVEST = 2;
    private static final int LEDGER_SWITCH_OUT = 4;
    private static final int LEDGER_SWITCH_IN = 5;

    private final TaConfirmMapper confirmMapper;
    private final ShareLedgerEntryMapper ledgerMapper;
    private final TradeOrderService tradeOrderService;
    private final FundSwitchService fundSwitchService;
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
                         FundSwitchService fundSwitchService,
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
        this.fundSwitchService = fundSwitchService;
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
            FeeRateMatch rateMatch = productService.resolvePurchaseFeeRate(product, order.getAmount());
            FeeCalculator.PurchaseBreakdown breakdown =
                    feeCalculator.calcPurchase(order.getAmount(), rateMatch.rate());
            BigDecimal shares = MoneyUtil.toYuan(breakdown.netAmount())
                    .divide(nav, SHARES_SCALE, RoundingMode.HALF_UP);
            tradeOrderService.advanceStatus(orderId, OrderActionEnum.SHARE_CONFIRM, operator, "TA 份额确认");
            confirm.setConfirmNo(nextConfirmNo());
            confirm.setConfirmShares(shares);
            confirm.setConfirmAmount(order.getAmount());
            confirm.setFee(breakdown.fee());
            confirm.setAppliedFeeRate(rateMatch.rate());
            confirm.setFeeRemark(rateMatch.remark());
            updateOrderConfirmInfo(orderId, shares, nav, breakdown.fee(), rateMatch.rate(), rateMatch.remark());
        } else {
            // 行锁串行化：同一客户×产品的并发赎回在持仓行上排队，余额校验、FIFO 批次与解冻扣减原子
            HoldingDO locked = holdingService.lockOrCreateHolding(order.getCustomerId(), order.getProductId());
            boolean byShares = order.getRedeemMode() != null && order.getRedeemMode() > 0
                    && order.getShares() != null && order.getShares().compareTo(BigDecimal.ZERO) > 0;
            BigDecimal redeemShares = byShares
                    ? order.getShares()
                    : MoneyUtil.toYuan(order.getAmount()).divide(nav, SHARES_SCALE, RoundingMode.HALF_UP);
            long grossAmountFen = byShares
                    ? MoneyUtil.toFen(redeemShares.multiply(nav))
                    : order.getAmount();
            if (locked.getShares().compareTo(redeemShares) < 0) {
                throw ErrorCodeConstants.HOLDING_INSUFFICIENT.exception();
            }
            TradeHoldingPort.RedeemFeeEstimate feeEst = holdingService.calcOrConsumeRedeemLots(
                    product, order.getCustomerId(), grossAmountFen, redeemShares,
                    confirm.getConfirmDate(), true);
            tradeOrderService.advanceStatus(orderId, OrderActionEnum.SHARE_CONFIRM, operator, "TA 份额确认");
            String confirmNo = nextConfirmNo();
            confirm.setConfirmNo(confirmNo);
            confirm.setConfirmShares(redeemShares);
            confirm.setConfirmAmount(feeEst.payoutFen());
            confirm.setFee(feeEst.feeFen());
            confirm.setAppliedFeeRate(feeEst.effectiveRate());
            confirm.setFeeRemark(feeEst.feeRemark());

            BigDecimal afterShares = locked.getShares().subtract(redeemShares);
            applyLedger(order.getCustomerId(), order.getProductId(), order.getProductCode(),
                    LEDGER_REDEEM, redeemShares.negate(), nav, grossAmountFen,
                    confirmNo, afterShares);
            long costDeduct = calcProportionalCostDeduct(locked, redeemShares);
            BigDecimal unfreezeShares = order.getFrozenShares() != null ? order.getFrozenShares() : BigDecimal.ZERO;
            holdingService.applyDeltaAndUnfreeze(locked, redeemShares.negate(), -costDeduct, unfreezeShares);
            updateOrderConfirmInfo(orderId, redeemShares, nav, feeEst.feeFen(),
                    feeEst.effectiveRate(), feeEst.feeRemark());
            // 返款单金额 = 净返款额
            updateOrderAmountForPayout(orderId, feeEst.payoutFen());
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
        holdingService.addLot(order.getCustomerId(), order.getProductId(),
                confirm.getConfirmNo(), confirm.getConfirmDate(), confirm.getConfirmShares());
        return confirm;
    }

    @Override
    public TaConfirmDO confirmSwitch(Long switchId, String operator) {
        return requiresNewTx.execute(status -> confirmSwitchInTx(switchId, operator));
    }

    private TaConfirmDO confirmSwitchInTx(Long switchId, String operator) {
        FundSwitchOrderDO sw = fundSwitchService.getValidSwitch(switchId);
        if (!"SUBMIT".equals(sw.getStatus())) {
            throw ErrorCodeConstants.ORDER_NOT_CONFIRMABLE.exception("仅待确认状态的基金转换可确认");
        }
        ProductDO fromProduct = productService.getValidProduct(sw.getFromProductId());
        ProductDO toProduct = productService.getValidProduct(sw.getToProductId());
        if ((fromProduct.getStatus() != null && fromProduct.getStatus() == 2)
                || (toProduct.getStatus() != null && toProduct.getStatus() != 0)) {
            throw new ServiceException(400, "转出或转入产品当前状态禁止基金转换确认");
        }
        if (fromProduct.getNav() == null || fromProduct.getNav().compareTo(BigDecimal.ZERO) <= 0
                || toProduct.getNav() == null || toProduct.getNav().compareTo(BigDecimal.ZERO) <= 0) {
            throw ErrorCodeConstants.PRODUCT_NAV_MISSING.exception();
        }
        // 双产品行锁按 productId 升序加锁，消除并发 A->B 与 B->A 死锁环
        Long minPid = Math.min(fromProduct.getId(), toProduct.getId());
        Long maxPid = Math.max(fromProduct.getId(), toProduct.getId());
        HoldingDO firstLock = holdingService.lockOrCreateHolding(sw.getCustomerId(), minPid);
        HoldingDO secondLock = holdingService.lockOrCreateHolding(sw.getCustomerId(), maxPid);
        HoldingDO fromHolding = fromProduct.getId().equals(minPid) ? firstLock : secondLock;
        HoldingDO toHolding = toProduct.getId().equals(minPid) ? firstLock : secondLock;

        BigDecimal outShares = sw.getSwitchShares();
        if (fromHolding.getShares().compareTo(outShares) < 0) {
            throw ErrorCodeConstants.HOLDING_INSUFFICIENT.exception();
        }

        LocalDate confirmDate = bizTradingDate();
        BigDecimal fromNav = fromProduct.getNav();
        BigDecimal toNav = toProduct.getNav();
        long outAmount = MoneyUtil.toFen(outShares.multiply(fromNav));
        TradeHoldingPort.RedeemFeeEstimate outFeeEst = holdingService.calcOrConsumeRedeemLots(
                fromProduct, sw.getCustomerId(), outAmount, outShares, confirmDate, true);
        long afterOutFen = Math.max(0L, outAmount - outFeeEst.feeFen());

        FeeRateMatch toRateMatch = productService.resolvePurchaseFeeRate(toProduct, afterOutFen);
        FeeRateMatch fromRateMatch = productService.resolvePurchaseFeeRate(fromProduct, outAmount);
        BigDecimal diffRate = toRateMatch.rate().compareTo(fromRateMatch.rate()) > 0
                ? toRateMatch.rate().subtract(fromRateMatch.rate()) : BigDecimal.ZERO;
        FeeCalculator.PurchaseBreakdown inBd = feeCalculator.calcPurchase(afterOutFen, diffRate);
        BigDecimal inShares = MoneyUtil.toYuan(inBd.netAmount()).divide(toNav, SHARES_SCALE, RoundingMode.HALF_UP);

        String diffPct = diffRate.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP) + "%";
        String remarkFull = "转出[" + outFeeEst.feeRemark() + "]；转入补差[" + diffPct + "]";
        String switchRemark = remarkFull.length() > 155 ? remarkFull.substring(0, 155) : remarkFull;

        fundSwitchService.markConfirmed(switchId, confirmDate, fromNav, toNav,
                outAmount, outFeeEst.feeFen(), inBd.fee(), inBd.netAmount(), inShares, switchRemark, operator);

        // 1. 转出产品扣减持仓、结转成本、解冻在途并写台账
        long costDeduct = calcProportionalCostDeduct(fromHolding, outShares);
        BigDecimal fromAfterShares = fromHolding.getShares().subtract(outShares);
        String outConfirmNo = nextConfirmNo();
        applyLedger(sw.getCustomerId(), fromProduct.getId(), fromProduct.getProductCode(),
                LEDGER_SWITCH_OUT, outShares.negate(), fromNav, outAmount, outConfirmNo, fromAfterShares);
        BigDecimal unfreeze = sw.getFrozenShares() != null ? sw.getFrozenShares() : outShares;
        holdingService.applyDeltaAndUnfreeze(fromHolding, outShares.negate(), -costDeduct, unfreeze);

        TaConfirmDO outConfirm = new TaConfirmDO();
        outConfirm.setConfirmNo(outConfirmNo);
        outConfirm.setOrderId(sw.getId());
        outConfirm.setOrderNo(sw.getSwitchNo());
        outConfirm.setBizType(BIZ_TYPE_SWITCH_OUT);
        outConfirm.setCustomerId(sw.getCustomerId());
        outConfirm.setCustomerName(sw.getCustomerName());
        outConfirm.setProductId(fromProduct.getId());
        outConfirm.setProductCode(fromProduct.getProductCode());
        outConfirm.setProductName(fromProduct.getName());
        outConfirm.setConfirmDate(confirmDate);
        outConfirm.setNav(fromNav);
        outConfirm.setConfirmShares(outShares);
        outConfirm.setConfirmAmount(outAmount);
        outConfirm.setFee(outFeeEst.feeFen());
        outConfirm.setAppliedFeeRate(outFeeEst.effectiveRate());
        outConfirm.setFeeRemark(truncate(outFeeEst.feeRemark(), 120));
        outConfirm.setStatus(0);
        confirmMapper.insert(outConfirm);

        // 2. 转入产品增加持仓、写入 FIFO 份额批次并写台账
        BigDecimal toAfterShares = toHolding.getShares().add(inShares);
        String inConfirmNo = nextConfirmNo();
        applyLedger(sw.getCustomerId(), toProduct.getId(), toProduct.getProductCode(),
                LEDGER_SWITCH_IN, inShares, toNav, inBd.netAmount(), inConfirmNo, toAfterShares);
        holdingService.applyDelta(toHolding, inShares, inBd.netAmount());
        holdingService.addLot(sw.getCustomerId(), toProduct.getId(), inConfirmNo, confirmDate, inShares);

        TaConfirmDO inConfirm = new TaConfirmDO();
        inConfirm.setConfirmNo(inConfirmNo);
        inConfirm.setOrderId(sw.getId());
        inConfirm.setOrderNo(sw.getSwitchNo());
        inConfirm.setBizType(BIZ_TYPE_SWITCH_IN);
        inConfirm.setCustomerId(sw.getCustomerId());
        inConfirm.setCustomerName(sw.getCustomerName());
        inConfirm.setProductId(toProduct.getId());
        inConfirm.setProductCode(toProduct.getProductCode());
        inConfirm.setProductName(toProduct.getName());
        inConfirm.setConfirmDate(confirmDate);
        inConfirm.setNav(toNav);
        inConfirm.setConfirmShares(inShares);
        inConfirm.setConfirmAmount(inBd.netAmount());
        inConfirm.setFee(inBd.fee());
        inConfirm.setAppliedFeeRate(diffRate);
        inConfirm.setFeeRemark(truncate("基金转入申购补差 " + diffPct, 120));
        inConfirm.setStatus(0);
        confirmMapper.insert(inConfirm);
        return inConfirm;
    }

    private static String truncate(String str, int maxLen) {
        if (str == null || str.length() <= maxLen) {
            return str;
        }
        return str.substring(0, maxLen);
    }

    /**
     * T+1 批量确认登记（分布式锁防多节点重入 + 游标分块扫描 + 单笔独立新事务，防止千万级 OOM 与事务级联回滚）。
     */
    @Override
    @DistributedLock(prefix = "sam:lock:ta:", key = "'batch-confirm'", waitMs = 3000L, leaseMs = 120_000L,
            message = "批量份额确认正在执行中，请稍后再试")
    public Map<String, Integer> batchConfirm(String operator) {
        int confirmedPurchase = 0;
        int confirmedRedeem = 0;
        int confirmedSwitch = 0;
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

        // 4. 待确认基金转换：双边份额确认与台账登记
        afterId = 0L;
        while (true) {
            List<FundSwitchOrderDO> batch = fundSwitchService.findPendingSwitchesAfterId(afterId, BATCH_SCAN_SIZE);
            if (batch.isEmpty()) {
                break;
            }
            for (FundSwitchOrderDO sw : batch) {
                try {
                    confirmSwitch(sw.getId(), operator);
                    confirmedSwitch++;
                } catch (Exception ex) {
                    failed++;
                    log.warn("[batchConfirm] switchId={} failed: {}", sw.getId(), ex.getMessage());
                }
            }
            afterId = batch.get(batch.size() - 1).getId();
        }

        Map<String, Integer> summary = new HashMap<>();
        summary.put("confirmedPurchase", confirmedPurchase);
        summary.put("confirmedRedeem", confirmedRedeem);
        summary.put("confirmedSwitch", confirmedSwitch);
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
            holdingService.addLot(customerId, productId, confirmNo, confirm.getConfirmDate(), shares);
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
        String key = serialService.dateKey("TA");
        return key + serialService.nextFormatted(key, 8);
    }

    private void updateOrderConfirmInfo(Long orderId, BigDecimal shares, BigDecimal nav,
                                        Long fee, BigDecimal appliedFeeRate, String feeRemark) {
        tradeOrderService.updateConfirmInfo(orderId, shares, nav, fee, appliedFeeRate, feeRemark);
    }

    private void updateOrderAmountForPayout(Long orderId, Long payout) {
        tradeOrderService.updateOrderAmount(orderId, payout);
    }
}
