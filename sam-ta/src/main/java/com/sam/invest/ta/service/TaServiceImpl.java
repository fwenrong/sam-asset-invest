package com.sam.invest.ta.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.lock.DistributedLock;
import com.sam.invest.common.pojo.PageParam;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.service.CustomerFundAccountService;
import com.sam.invest.customer.service.CustomerService;
import com.sam.invest.holding.dal.dataobject.HoldingDO;
import com.sam.invest.holding.service.HoldingService;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.dal.dataobject.ProductNavDO;
import com.sam.invest.product.service.FeeRateMatch;
import com.sam.invest.product.service.NavCorrectionPort;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.service.SettlementService;
import com.sam.invest.system.enums.ApprovalActionType;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.system.service.approval.ApprovalPolicyChecker;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.ta.dal.dataobject.HugeRedeemDecisionDO;
import com.sam.invest.ta.dal.dataobject.MoneyFundAccrualDO;
import com.sam.invest.ta.dal.dataobject.ProductFeeAccrualDO;
import com.sam.invest.ta.dal.dataobject.ProductNavCorrectionDO;
import com.sam.invest.ta.dal.dataobject.ShareLedgerEntryDO;
import com.sam.invest.ta.dal.dataobject.TaConfirmAggRow;
import com.sam.invest.ta.dal.dataobject.TaConfirmDO;
import com.sam.invest.ta.dal.mysql.HugeRedeemDecisionMapper;
import com.sam.invest.ta.dal.mysql.MoneyFundAccrualMapper;
import com.sam.invest.ta.dal.mysql.ProductFeeAccrualMapper;
import com.sam.invest.ta.dal.mysql.ProductNavCorrectionMapper;
import com.sam.invest.ta.dal.mysql.ShareLedgerEntryMapper;
import com.sam.invest.ta.dal.mysql.TaConfirmMapper;
import com.sam.invest.ta.enums.ErrorCodeConstants;
import com.sam.invest.trade.controller.vo.OrderCancelReqVO;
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
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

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
public class TaServiceImpl implements TaService, NavCorrectionPort {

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
    private static final int LEDGER_MF_YIELD = 6;
    private static final int BIZ_TYPE_MF_YIELD = 6;
    private static final int BIZ_TYPE_FAST_REDEEM = 7;
    private static final int BIZ_TYPE_REVERSE = 8;
    private static final int LEDGER_REVERSE = 8;
    private static final BigDecimal DAYS_PER_YEAR = BigDecimal.valueOf(365);

    private final TaConfirmMapper confirmMapper;
    private final ShareLedgerEntryMapper ledgerMapper;
    private final HugeRedeemDecisionMapper hugeRedeemDecisionMapper;
    private final MoneyFundAccrualMapper moneyFundAccrualMapper;
    private final ProductFeeAccrualMapper feeAccrualMapper;
    private final ProductNavCorrectionMapper navCorrectionMapper;
    private final TradeOrderService tradeOrderService;
    private final FundSwitchService fundSwitchService;
    private final ProductService productService;
    private final HoldingService holdingService;
    private final SettlementService settlementService;
    private final CustomerService customerService;
    private final CustomerFundAccountService fundAccountService;
    private final FeeCalculator feeCalculator;
    private final SerialService serialService;
    private final TradeCalendarService tradeCalendarService;
    private final DataScopeService dataScopeService;
    private final ApprovalPolicyChecker approvalPolicyChecker;
    private final TransactionTemplate requiresNewTx;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    public TaServiceImpl(TaConfirmMapper confirmMapper,
                         ShareLedgerEntryMapper ledgerMapper,
                         HugeRedeemDecisionMapper hugeRedeemDecisionMapper,
                         MoneyFundAccrualMapper moneyFundAccrualMapper,
                         ProductFeeAccrualMapper feeAccrualMapper,
                         ProductNavCorrectionMapper navCorrectionMapper,
                         TradeOrderService tradeOrderService,
                         FundSwitchService fundSwitchService,
                         ProductService productService,
                         HoldingService holdingService,
                         SettlementService settlementService,
                         CustomerService customerService,
                         CustomerFundAccountService fundAccountService,
                         FeeCalculator feeCalculator,
                         SerialService serialService,
                         TradeCalendarService tradeCalendarService,
                         DataScopeService dataScopeService,
                         ApprovalPolicyChecker approvalPolicyChecker,
                         PlatformTransactionManager transactionManager) {
        this.confirmMapper = confirmMapper;
        this.ledgerMapper = ledgerMapper;
        this.hugeRedeemDecisionMapper = hugeRedeemDecisionMapper;
        this.moneyFundAccrualMapper = moneyFundAccrualMapper;
        this.feeAccrualMapper = feeAccrualMapper;
        this.navCorrectionMapper = navCorrectionMapper;
        this.tradeOrderService = tradeOrderService;
        this.fundSwitchService = fundSwitchService;
        this.productService = productService;
        this.holdingService = holdingService;
        this.settlementService = settlementService;
        this.customerService = customerService;
        this.fundAccountService = fundAccountService;
        this.feeCalculator = feeCalculator;
        this.serialService = serialService;
        this.tradeCalendarService = tradeCalendarService;
        this.dataScopeService = dataScopeService;
        this.approvalPolicyChecker = approvalPolicyChecker;
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.requiresNewTx = template;
    }

    @Override
    public TaConfirmDO confirmOrder(Long orderId, String operator) {
        return requiresNewTx.execute(status -> confirmOrderInTx(orderId, operator));
    }

    @Override
    public void confirmFromOfd(Long orderId, OfdConfirmation report, String operator) {
        requiresNewTx.executeWithoutResult(status -> {
            TradeOrderDO order = tradeOrderService.getValidOrder(orderId);
            boolean purchase = order.getBizType() == BIZ_TYPE_PURCHASE;
            boolean canConfirm = (purchase ? OrderStatusEnum.PAID : OrderStatusEnum.SUBMIT).name().equals(order.getStatus());
            boolean needsRegistration = purchase && (canConfirm || OrderStatusEnum.CONFIRMED.name().equals(order.getStatus()));
            if (needsRegistration) {
                holdingService.lockOrCreateHolding(order.getCustomerId(), order.getProductId());
            }
            TaConfirmDO result = canConfirm ? confirmOrderInTx(orderId, operator) : confirmMapper.selectByOrderId(orderId);
            if (result == null || !Integer.valueOf(0).equals(result.getStatus())) {
                throw ErrorCodeConstants.ORDER_NOT_CONFIRMABLE.exception();
            }
            if (report.nav() == null || result.getNav() == null || report.nav().compareTo(result.getNav()) != 0
                    || report.shares() == null || result.getConfirmShares() == null
                    || report.shares().compareTo(result.getConfirmShares()) != 0
                    || result.getConfirmAmount() == null || report.amount() != result.getConfirmAmount()
                    || report.fee() != (result.getFee() == null ? 0L : result.getFee())) {
                throw new ServiceException(400, "OFD 回盘净值、份额、金额或费用与本地正式确认结果不一致");
            }
            if (needsRegistration) {
                registerPurchaseInTx(orderId, operator);
            }
        });
    }

    private ProductNavDO requireOfficialNav(Long productId, LocalDate navDate) {
        ProductNavDO point = productService.findOfficialNav(productId, navDate);
        if (point == null) {
            throw ErrorCodeConstants.PRODUCT_NAV_MISSING.exception("缺少申请日 " + navDate + " 的正式净值");
        }
        return point;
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
        if (purchase && Integer.valueOf(1).equals(order.getOrderKind())
                && Integer.valueOf(3).equals(product.getStatus())) {
            throw ErrorCodeConstants.ORDER_NOT_CONFIRMABLE.exception("产品仍在募集期，请待成立日统一执行募集成立折算");
        }
        if (purchase && Integer.valueOf(1).equals(order.getCallbackConfirmed())
                && (order.getCoolingUntil() == null || LocalDateTime.now().isBefore(order.getCoolingUntil()))) {
            throw com.sam.invest.trade.enums.ErrorCodeConstants.COOLING_PERIOD_ACTIVE.exception();
        }
        ProductNavDO officialNav = requireOfficialNav(product.getId(), order.getApplyDate());
        BigDecimal nav = officialNav.getNav();

        TaConfirmDO confirm = new TaConfirmDO();
        confirm.setOrderId(order.getId());
        confirm.setOrderNo(order.getOrderNo());
        confirm.setBizType(purchase ? 0 : 1);
        confirm.setCustomerId(order.getCustomerId());
        confirm.setCustomerName(order.getCustomerName());
        confirm.setProductId(order.getProductId());
        confirm.setProductCode(order.getProductCode());
        confirm.setProductName(order.getProductName());
        confirm.setApplyDate(order.getApplyDate());
        confirm.setConfirmDate(bizTradingDate());
        confirm.setNav(nav);
        confirm.setProductNavId(officialNav.getId());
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
        ProductNavDO fromPoint = requireOfficialNav(fromProduct.getId(), sw.getApplyDate());
        ProductNavDO toPoint = requireOfficialNav(toProduct.getId(), sw.getApplyDate());
        BigDecimal fromNav = fromPoint.getNav();
        BigDecimal toNav = toPoint.getNav();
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
        outConfirm.setApplyDate(sw.getApplyDate());
        outConfirm.setConfirmDate(confirmDate);
        outConfirm.setNav(fromNav);
        outConfirm.setProductNavId(fromPoint.getId());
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
        inConfirm.setApplyDate(sw.getApplyDate());
        inConfirm.setConfirmDate(confirmDate);
        inConfirm.setNav(toNav);
        inConfirm.setProductNavId(toPoint.getId());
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
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        LambdaQueryWrapper<TaConfirmDO> qw = new LambdaQueryWrapper<TaConfirmDO>()
                .eq(customerId != null, TaConfirmDO::getCustomerId, customerId)
                .eq(productId != null, TaConfirmDO::getProductId, productId)
                .orderByDesc(TaConfirmDO::getId);
        if (!scope.isAllOrg()) {
            qw.inSql(TaConfirmDO::getProductId,
                    "SELECT id FROM product WHERE deleted = 0 AND org_code = '" + scope.getOrgCode().replace("'", "") + "'");
        }
        if (scope.isProductTypeRestricted()) {
            String ptList = scope.getAllowedProductTypes().stream().map(String::valueOf).collect(Collectors.joining(","));
            qw.inSql(TaConfirmDO::getProductId,
                    "SELECT id FROM product WHERE deleted = 0 AND type IN (" + ptList + ")");
        }
        Page<TaConfirmDO> page = confirmMapper.selectPage(new Page<>(pageNo, pageSize), qw);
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

    @Override
    @DistributedLock(prefix = "sam:lock:ta:ipo:", key = "#productId", waitMs = 3000L, leaseMs = 60_000L,
            message = "募集成立份额折算正在执行，请勿重复操作")
    public Map<String, Object> establishIpo(Long productId, LocalDate establishDate, String operator) {
        ProductDO product = productService.getValidProduct(productId);
        if (!Integer.valueOf(3).equals(product.getStatus())) {
            throw new ServiceException(400, "仅募集中（status=3）的产品可执行基金成立折算");
        }
        LocalDate estDate = establishDate != null ? establishDate : bizTradingDate();
        List<TradeOrderDO> subs = tradeOrderService.findPaidSubscriptions(productId);
        int converted = 0;
        int failed = 0;
        BigDecimal totalShares = BigDecimal.ZERO;
        BigDecimal parNav = BigDecimal.ONE;
        BigDecimal interestRate = product.getRaiseInterestRate() == null
                ? BigDecimal.ZERO : product.getRaiseInterestRate();

        for (TradeOrderDO order : subs) {
            try {
                BigDecimal added = requiresNewTx.execute(st -> {
                    TradeOrderDO fresh = tradeOrderService.getValidOrder(order.getId());
                    if (!OrderStatusEnum.PAID.name().equals(fresh.getStatus())) {
                        return BigDecimal.ZERO;
                    }
                    long days = fresh.getApplyDate() != null && estDate.isAfter(fresh.getApplyDate())
                            ? ChronoUnit.DAYS.between(fresh.getApplyDate(), estDate) : 0L;
                    long interestFen = days > 0 && interestRate.compareTo(BigDecimal.ZERO) > 0
                            ? MoneyUtil.toFen(MoneyUtil.toYuan(fresh.getAmount())
                                    .multiply(interestRate)
                                    .multiply(BigDecimal.valueOf(days))
                                    .divide(BigDecimal.valueOf(365), 2, RoundingMode.HALF_UP))
                            : 0L;
                    FeeRateMatch rateMatch = productService.resolvePurchaseFeeRate(product, fresh.getAmount());
                    FeeCalculator.PurchaseBreakdown bd = feeCalculator.calcPurchase(fresh.getAmount(), rateMatch.rate());
                    long totalNetFen = bd.netAmount() + interestFen;
                    BigDecimal shares = MoneyUtil.toYuan(totalNetFen).divide(parNav, SHARES_SCALE, RoundingMode.HALF_UP);

                    HoldingDO locked = holdingService.lockOrCreateHolding(fresh.getCustomerId(), productId);
                    tradeOrderService.advanceStatus(fresh.getId(), OrderActionEnum.SHARE_CONFIRM, operator, "募集成立按面值确认");
                    tradeOrderService.advanceStatus(fresh.getId(), OrderActionEnum.REGISTER, operator, "募集成立份额登记");
                    String feeNote = "募集成立面值1.0000折算（含募集期利息 ¥" + MoneyUtil.toYuanPlain(interestFen) + "）";
                    updateOrderConfirmInfo(fresh.getId(), shares, parNav, bd.fee(), rateMatch.rate(),
                            truncate(feeNote, 120));

                    String confirmNo = nextConfirmNo();
                    TaConfirmDO confirm = new TaConfirmDO();
                    confirm.setConfirmNo(confirmNo);
                    confirm.setOrderId(fresh.getId());
                    confirm.setOrderNo(fresh.getOrderNo());
                    confirm.setBizType(BIZ_TYPE_PURCHASE);
                    confirm.setCustomerId(fresh.getCustomerId());
                    confirm.setCustomerName(fresh.getCustomerName());
                    confirm.setProductId(productId);
                    confirm.setProductCode(product.getProductCode());
                    confirm.setProductName(product.getName());
                    confirm.setConfirmDate(estDate);
                    confirm.setNav(parNav);
                    confirm.setConfirmShares(shares);
                    confirm.setConfirmAmount(totalNetFen);
                    confirm.setFee(bd.fee());
                    confirm.setAppliedFeeRate(rateMatch.rate());
                    confirm.setFeeRemark(truncate(feeNote, 120));
                    confirm.setStatus(0);
                    confirmMapper.insert(confirm);

                    BigDecimal afterShares = locked.getShares().add(shares);
                    applyLedger(fresh.getCustomerId(), productId, product.getProductCode(),
                            LEDGER_PURCHASE, shares, parNav, totalNetFen, confirmNo, afterShares);
                    holdingService.applyDelta(locked, shares, totalNetFen);
                    holdingService.addLot(fresh.getCustomerId(), productId, confirmNo, estDate, shares);
                    return shares;
                });
                if (added != null && added.compareTo(BigDecimal.ZERO) > 0) {
                    converted++;
                    totalShares = totalShares.add(added);
                }
            } catch (Exception ex) {
                failed++;
                log.warn("[establishIpo] orderId={} failed: {}", order.getId(), ex.getMessage());
            }
        }
        productService.markEstablished(productId, estDate);
        ProductDO updated = productService.getValidProduct(productId);
        Map<String, Object> res = new HashMap<>();
        res.put("productId", productId);
        res.put("establishDate", estDate.toString());
        res.put("newStatus", updated.getStatus());
        res.put("convertedCount", converted);
        res.put("failedCount", failed);
        res.put("totalShares", totalShares);
        return res;
    }

    @Override
    public Map<String, Object> checkHugeRedeem(Long productId, LocalDate tradeDate) {
        ProductDO product = productService.getValidProduct(productId);
        LocalDate targetDate = tradeDate != null ? tradeDate : bizTradingDate();
        BigDecimal nav = product.getNav() != null && product.getNav().compareTo(BigDecimal.ZERO) > 0
                ? product.getNav() : BigDecimal.ONE;
        BigDecimal prevTotalShares = holdingService.sumProductTotalShares(productId);
        BigDecimal redeemShares = nonNullDec(tradeOrderService.sumDayRedeemShares(productId, targetDate));
        long purchaseAmt = nonNullLong(tradeOrderService.sumDayPurchaseAmountByProduct(productId, targetDate));
        BigDecimal purchaseShares = MoneyUtil.toYuan(purchaseAmt).divide(nav, SHARES_SCALE, RoundingMode.HALF_UP);
        BigDecimal netRedeem = redeemShares.subtract(purchaseShares);
        BigDecimal threshold = product.effectiveHugeRedeemThreshold();
        BigDecimal ratio = prevTotalShares.compareTo(BigDecimal.ZERO) > 0
                ? netRedeem.divide(prevTotalShares, 4, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        boolean triggered = prevTotalShares.compareTo(BigDecimal.ZERO) > 0 && ratio.compareTo(threshold) > 0;
        BigDecimal quotaShares = prevTotalShares.multiply(threshold).add(purchaseShares)
                .setScale(SHARES_SCALE, RoundingMode.DOWN).max(BigDecimal.ZERO);

        Map<String, Object> map = new HashMap<>();
        map.put("productId", productId);
        map.put("tradeDate", targetDate.toString());
        map.put("prevTotalShares", prevTotalShares);
        map.put("redeemAppliedShares", redeemShares);
        map.put("purchaseAppliedShares", purchaseShares);
        map.put("netRedeemShares", netRedeem);
        map.put("ratio", ratio);
        map.put("threshold", threshold);
        map.put("policy", product.effectiveHugeRedeemPolicy());
        map.put("quotaShares", quotaShares);
        map.put("triggered", triggered);
        return map;
    }

    @Override
    @DistributedLock(prefix = "sam:lock:ta:huge:", key = "#productId", waitMs = 3000L, leaseMs = 60_000L,
            message = "巨额赎回处置正在执行，请勿重复操作")
    public HugeRedeemDecisionDO processHugeRedeem(Long productId, LocalDate tradeDate, String policy, String operator) {
        ProductDO product = productService.getValidProduct(productId);
        LocalDate targetDate = tradeDate != null ? tradeDate : bizTradingDate();
        String chosenPolicy = StringUtils.hasText(policy) ? policy.trim().toUpperCase() : product.effectiveHugeRedeemPolicy();
        Map<String, Object> stats = checkHugeRedeem(productId, targetDate);

        BigDecimal prevTotal = (BigDecimal) stats.get("prevTotalShares");
        BigDecimal redeemApplied = (BigDecimal) stats.get("redeemAppliedShares");
        BigDecimal purchaseApplied = (BigDecimal) stats.get("purchaseAppliedShares");
        BigDecimal netRedeem = (BigDecimal) stats.get("netRedeemShares");
        BigDecimal ratio = (BigDecimal) stats.get("ratio");
        BigDecimal threshold = (BigDecimal) stats.get("threshold");
        BigDecimal quotaShares = (BigDecimal) stats.get("quotaShares");
        boolean triggered = Boolean.TRUE.equals(stats.get("triggered"));
        if (!triggered) {
            throw new ServiceException(400, "当日净赎回比例未超过巨额赎回阈值，无需巨额赎回处置");
        }

        LocalDate nextTradeDate = tradeCalendarService.addTradingDays(targetDate, 1);
        LocalDate nextConfirmDate = tradeCalendarService.addTradingDays(nextTradeDate, 1);
        List<TradeOrderDO> submitRedeems = tradeOrderService.findDaySubmitRedeems(productId, targetDate);

        BigDecimal confirmedTotal = BigDecimal.ZERO;
        BigDecimal deferredTotal = BigDecimal.ZERO;
        BigDecimal cancelledTotal = BigDecimal.ZERO;
        BigDecimal confirmRatio = BigDecimal.ZERO;

        if (ProductDO.HUGE_POLICY_DEFER.equals(chosenPolicy)) {
            for (TradeOrderDO order : submitRedeems) {
                BigDecimal sh = nonNullDec(order.getFrozenShares() != null ? order.getFrozenShares() : order.getShares());
                requiresNewTx.executeWithoutResult(st -> tradeOrderService.markOrderHugeDeferred(
                        order.getId(), nextTradeDate, nextConfirmDate, 1, operator,
                        "触发巨额赎回(" + ratio.multiply(BigDecimal.valueOf(100)) + "%)，整单顺延至 " + nextTradeDate));
                deferredTotal = deferredTotal.add(sh);
            }
        } else if (ProductDO.HUGE_POLICY_CANCEL.equals(chosenPolicy)) {
            for (TradeOrderDO order : submitRedeems) {
                BigDecimal sh = nonNullDec(order.getFrozenShares() != null ? order.getFrozenShares() : order.getShares());
                requiresNewTx.executeWithoutResult(st -> {
                    OrderCancelReqVO c = new OrderCancelReqVO();
                    c.setId(order.getId());
                    c.setReason("触发巨额赎回（超额整单撤销，释放冻结份额）");
                    tradeOrderService.cancelOrder(c);
                });
                cancelledTotal = cancelledTotal.add(sh);
            }
        } else if (ProductDO.HUGE_POLICY_PRORATA.equals(chosenPolicy)) {
            confirmRatio = redeemApplied.compareTo(BigDecimal.ZERO) > 0
                    ? quotaShares.divide(redeemApplied, 6, RoundingMode.DOWN).min(BigDecimal.ONE)
                    : BigDecimal.ZERO;
            final BigDecimal ratioUsed = confirmRatio;
            ProductNavDO officialNav = requireOfficialNav(productId, targetDate);
            final BigDecimal confirmNav = officialNav.getNav();
            for (TradeOrderDO order : submitRedeems) {
                BigDecimal origShares = nonNullDec(order.getFrozenShares() != null ? order.getFrozenShares() : order.getShares());
                BigDecimal partShares = origShares.multiply(ratioUsed).setScale(SHARES_SCALE, RoundingMode.DOWN);
                BigDecimal remainShares = origShares.subtract(partShares).max(BigDecimal.ZERO);
                boolean cancelRemain = Integer.valueOf(1).equals(order.getLargeRedeemAction());

                if (partShares.compareTo(BigDecimal.ZERO) <= 0) {
                    if (cancelRemain) {
                        requiresNewTx.executeWithoutResult(st -> {
                            OrderCancelReqVO c = new OrderCancelReqVO();
                            c.setId(order.getId());
                            c.setReason("巨额赎回按比例确认额度为 0，撤销剩余份额");
                            tradeOrderService.cancelOrder(c);
                        });
                        cancelledTotal = cancelledTotal.add(origShares);
                    } else {
                        requiresNewTx.executeWithoutResult(st -> tradeOrderService.markOrderHugeDeferred(
                                order.getId(), nextTradeDate, nextConfirmDate, 1, operator,
                                "巨额赎回比例额度已满，顺延至 " + nextTradeDate));
                        deferredTotal = deferredTotal.add(origShares);
                    }
                    continue;
                }

                requiresNewTx.executeWithoutResult(st -> {
                    HoldingDO locked = holdingService.lockOrCreateHolding(order.getCustomerId(), order.getProductId());
                    long grossFen = MoneyUtil.toFen(partShares.multiply(confirmNav));
                    TradeHoldingPort.RedeemFeeEstimate feeEst = holdingService.calcOrConsumeRedeemLots(
                            product, order.getCustomerId(), grossFen, partShares, targetDate, true);
                    tradeOrderService.advanceStatus(order.getId(), OrderActionEnum.SHARE_CONFIRM, operator,
                            "巨额赎回按比例确认 " + partShares + " 份");
                    String confirmNo = nextConfirmNo();
                    TaConfirmDO confirm = new TaConfirmDO();
                    confirm.setConfirmNo(confirmNo);
                    confirm.setOrderId(order.getId());
                    confirm.setOrderNo(order.getOrderNo());
                    confirm.setBizType(BIZ_TYPE_REDEEM);
                    confirm.setCustomerId(order.getCustomerId());
                    confirm.setCustomerName(order.getCustomerName());
                    confirm.setProductId(productId);
                    confirm.setProductCode(product.getProductCode());
                    confirm.setProductName(product.getName());
                    confirm.setApplyDate(order.getApplyDate());
                    confirm.setConfirmDate(targetDate);
                    confirm.setNav(confirmNav);
                    confirm.setProductNavId(officialNav.getId());
                    confirm.setConfirmShares(partShares);
                    confirm.setConfirmAmount(feeEst.payoutFen());
                    confirm.setFee(feeEst.feeFen());
                    confirm.setAppliedFeeRate(feeEst.effectiveRate());
                    confirm.setFeeRemark(truncate("巨额比例确认：" + feeEst.feeRemark(), 120));
                    confirm.setStatus(0);
                    confirmMapper.insert(confirm);

                    BigDecimal afterShares = locked.getShares().subtract(partShares);
                    applyLedger(order.getCustomerId(), productId, product.getProductCode(),
                            LEDGER_REDEEM, partShares.negate(), confirmNav, grossFen, confirmNo, afterShares);
                    long costDeduct = calcProportionalCostDeduct(locked, partShares);

                    if (remainShares.compareTo(BigDecimal.ZERO) > 0 && !cancelRemain) {
                        // 顺延余下份额：仅解冻已确认 partShares，让 remainShares 继续作为顺延子单的在途冻结份额
                        holdingService.applyDeltaAndUnfreeze(locked, partShares.negate(), -costDeduct, partShares);
                        tradeOrderService.splitDeferredRedeemOrder(order, remainShares, nextTradeDate, operator);
                    } else {
                        // 取消未确认余下份额：全部解冻原始冻结份额
                        holdingService.applyDeltaAndUnfreeze(locked, partShares.negate(), -costDeduct, origShares);
                    }
                    updateOrderConfirmInfo(order.getId(), partShares, confirmNav, feeEst.feeFen(),
                            feeEst.effectiveRate(), truncate("巨额按比例确认（" + ratioUsed + "）", 120));
                    updateOrderAmountForPayout(order.getId(), feeEst.payoutFen());
                    settlementService.createRedeemBill(order.getId(), null);
                });
                confirmedTotal = confirmedTotal.add(partShares);
                if (remainShares.compareTo(BigDecimal.ZERO) > 0) {
                    if (cancelRemain) {
                        cancelledTotal = cancelledTotal.add(remainShares);
                    } else {
                        deferredTotal = deferredTotal.add(remainShares);
                    }
                }
            }
        } else {
            throw new ServiceException(400, "不支持的巨额赎回策略：" + chosenPolicy);
        }

        HugeRedeemDecisionDO decision = hugeRedeemDecisionMapper.selectByProductAndDate(productId, targetDate);
        if (decision == null) {
            decision = new HugeRedeemDecisionDO();
            decision.setProductId(productId);
            decision.setProductCode(product.getProductCode());
            decision.setProductName(product.getName());
            decision.setTradeDate(targetDate);
            decision.setPrevTotalShares(prevTotal);
            decision.setRedeemAppliedShares(redeemApplied);
            decision.setPurchaseAppliedShares(purchaseApplied);
            decision.setNetRedeemShares(netRedeem);
            decision.setRatio(ratio);
            decision.setThreshold(threshold);
            decision.setPolicy(chosenPolicy);
            decision.setQuotaShares(quotaShares);
            decision.setConfirmRatio(confirmRatio);
            decision.setConfirmedShares(confirmedTotal);
            decision.setDeferredShares(deferredTotal);
            decision.setCancelledShares(cancelledTotal);
            decision.setStatus("PROCESSED");
            decision.setOperator(operator);
            decision.setRemark("触发巨额赎回并完成处置：" + chosenPolicy);
            hugeRedeemDecisionMapper.insert(decision);
        } else {
            decision.setPolicy(chosenPolicy);
            decision.setConfirmRatio(confirmRatio);
            decision.setConfirmedShares(confirmedTotal);
            decision.setDeferredShares(deferredTotal);
            decision.setCancelledShares(cancelledTotal);
            decision.setStatus("PROCESSED");
            decision.setOperator(operator);
            hugeRedeemDecisionMapper.updateById(decision);
        }
        return decision;
    }

    @Override
    public PageResult<HugeRedeemDecisionDO> getHugeRedeemPage(Long productId, int pageNo, int pageSize) {
        Page<HugeRedeemDecisionDO> page = hugeRedeemDecisionMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<HugeRedeemDecisionDO>()
                        .eq(productId != null, HugeRedeemDecisionDO::getProductId, productId)
                        .orderByDesc(HugeRedeemDecisionDO::getId));
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    @DistributedLock(prefix = "sam:lock:ta:mf:", key = "#productId", waitMs = 3000L, leaseMs = 60_000L,
            message = "货币基金收益结转正在执行，请勿重复操作")
    public Map<String, Object> settleMoneyFundYield(Long productId, LocalDate yieldDate,
                                                    BigDecimal profit10k, BigDecimal annualized7d, String operator) {
        ProductDO product = productService.getValidProduct(productId);
        if (!Integer.valueOf(ProductDO.TYPE_MONEY).equals(product.getType())) {
            throw new ServiceException(400, "仅货币型基金（type=3）支持万份收益每日结转");
        }
        if (profit10k == null || profit10k.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ServiceException(400, "每万份收益必须大于 0");
        }
        LocalDate targetDate = yieldDate != null ? yieldDate : bizTradingDate();
        BigDecimal effective7d = annualized7d != null ? annualized7d
                : profit10k.multiply(BigDecimal.valueOf(365))
                        .divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP);

        int settledCount = 0;
        int skippedCount = 0;
        BigDecimal totalGainShares = BigDecimal.ZERO;
        BigDecimal parNav = BigDecimal.ONE;
        long afterId = 0L;

        while (true) {
            List<HoldingDO> chunk = holdingService.listPositiveHoldingsByProductAfterId(productId, afterId, BATCH_SCAN_SIZE);
            if (chunk.isEmpty()) {
                break;
            }
            for (HoldingDO h : chunk) {
                BigDecimal gained = requiresNewTx.execute(st -> {
                    if (moneyFundAccrualMapper.selectByProductCustomerDate(productId, h.getCustomerId(), targetDate) != null) {
                        return null;
                    }
                    HoldingDO locked = holdingService.lockOrCreateHolding(h.getCustomerId(), productId);
                    BigDecimal sharesBefore = locked.getShares();
                    if (sharesBefore.compareTo(BigDecimal.ZERO) <= 0) {
                        return BigDecimal.ZERO;
                    }
                    BigDecimal gain = sharesBefore.multiply(profit10k)
                            .divide(BigDecimal.valueOf(10000), SHARES_SCALE, RoundingMode.HALF_UP);
                    if (gain.compareTo(BigDecimal.ZERO) <= 0) {
                        return BigDecimal.ZERO;
                    }
                    long gainFen = MoneyUtil.toFen(gain);
                    String confirmNo = nextConfirmNo();
                    BigDecimal afterShares = sharesBefore.add(gain);
                    applyLedger(h.getCustomerId(), productId, product.getProductCode(),
                            LEDGER_MF_YIELD, gain, parNav, gainFen, confirmNo, afterShares);
                    holdingService.applyDelta(locked, gain, gainFen);
                    holdingService.addLot(h.getCustomerId(), productId, confirmNo, targetDate, gain);

                    MoneyFundAccrualDO acc = new MoneyFundAccrualDO();
                    acc.setProductId(productId);
                    acc.setCustomerId(h.getCustomerId());
                    acc.setAccrualDate(targetDate);
                    acc.setHoldingShares(sharesBefore);
                    acc.setProfit10k(profit10k);
                    acc.setSharesGain(gain);
                    acc.setLedgerNo(confirmNo);
                    moneyFundAccrualMapper.insert(acc);
                    return gain;
                });
                if (gained == null) {
                    skippedCount++;
                } else if (gained.compareTo(BigDecimal.ZERO) > 0) {
                    settledCount++;
                    totalGainShares = totalGainShares.add(gained);
                }
            }
            afterId = chunk.get(chunk.size() - 1).getId();
        }
        productService.updateMoneyFundYield(productId, targetDate, profit10k, effective7d);

        Map<String, Object> summary = new HashMap<>();
        summary.put("productId", productId);
        summary.put("yieldDate", targetDate.toString());
        summary.put("profit10k", profit10k);
        summary.put("annualized7d", effective7d);
        summary.put("settledCount", settledCount);
        summary.put("skippedCount", skippedCount);
        summary.put("totalGainShares", totalGainShares);
        return summary;
    }

    @Override
    public PageResult<MoneyFundAccrualDO> getMoneyFundAccrualPage(Long productId, Long customerId, int pageNo, int pageSize) {
        Page<MoneyFundAccrualDO> page = moneyFundAccrualMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<MoneyFundAccrualDO>()
                        .eq(productId != null, MoneyFundAccrualDO::getProductId, productId)
                        .eq(customerId != null, MoneyFundAccrualDO::getCustomerId, customerId)
                        .orderByDesc(MoneyFundAccrualDO::getId));
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    public TaConfirmDO reverseConfirm(Long confirmId, String reason, boolean refundCash, String operator) {
        if (!StringUtils.hasText(reason)) {
            throw new ServiceException(400, "请填写错账冲正原因");
        }
        TaConfirmDO preCheck = confirmMapper.selectById(confirmId);
        if (preCheck != null) {
            productService.getValidProduct(preCheck.getProductId());
            approvalPolicyChecker.checkDirectAllowed(ApprovalActionType.TA_REVERSAL_ADJUST,
                    preCheck.getConfirmAmount(), "TA 错账冲正已启用双人复核，请提交复核工单审批后生效");
        }
        return requiresNewTx.execute(status -> {
            TaConfirmDO orig = confirmMapper.selectById(confirmId);
            if (orig == null) {
                throw ErrorCodeConstants.ORDER_NOT_CONFIRMABLE.exception("TA 确认记录不存在");
            }
            if (!Integer.valueOf(0).equals(orig.getStatus())) {
                throw new ServiceException(400, "该确认记录已冲正或属于红冲分录，不可重复冲正");
            }
            LocalDateTime now = LocalDateTime.now();
            int flipped = confirmMapper.update(null, new LambdaUpdateWrapper<TaConfirmDO>()
                    .eq(TaConfirmDO::getId, confirmId)
                    .eq(TaConfirmDO::getStatus, 0)
                    .set(TaConfirmDO::getStatus, 1)
                    .set(TaConfirmDO::getReverseReason, reason)
                    .set(TaConfirmDO::getReverseTime, now)
                    .set(TaConfirmDO::getReverseOperator, operator)
                    .set(TaConfirmDO::getUpdater, operator));
            if (flipped == 0) {
                throw new ServiceException(400, "确认记录状态已变更，请勿并发重复冲正");
            }

            ProductDO product = productService.getValidProduct(orig.getProductId());
            HoldingDO locked = holdingService.lockOrCreateHolding(orig.getCustomerId(), orig.getProductId());
            BigDecimal origShares = nonNullDec(orig.getConfirmShares());
            long origAmt = nonNullLong(orig.getConfirmAmount());
            int origBiz = orig.getBizType() == null ? 0 : orig.getBizType();

            TradeOrderDO linkedOrder = orig.getOrderId() != null
                    && (origBiz == BIZ_TYPE_PURCHASE || origBiz == BIZ_TYPE_REDEEM || origBiz == BIZ_TYPE_FAST_REDEEM)
                    ? tradeOrderService.getValidOrder(orig.getOrderId()) : null;

            boolean addedShares = (origBiz == BIZ_TYPE_PURCHASE || origBiz == BIZ_TYPE_REINVEST
                    || origBiz == BIZ_TYPE_SWITCH_IN || origBiz == BIZ_TYPE_MF_YIELD);
            boolean purchaseUnregistered = origBiz == BIZ_TYPE_PURCHASE && linkedOrder != null
                    && OrderStatusEnum.CONFIRMED.name().equals(linkedOrder.getStatus());

            String reverseKey = serialService.dateKey("CZ");
            String reverseNo = reverseKey + serialService.nextFormatted(reverseKey, 8);
            LocalDate bizDate = bizTradingDate();

            if (!purchaseUnregistered) {
                BigDecimal available = locked.getShares()
                        .subtract(locked.getFrozenShares() == null ? BigDecimal.ZERO : locked.getFrozenShares())
                        .max(BigDecimal.ZERO);
                if (addedShares) {
                    if (available.compareTo(origShares) < 0) {
                        throw ErrorCodeConstants.HOLDING_INSUFFICIENT.exception(
                                "当前可用份额 " + available + " 不足以冲正扣减 " + origShares + " 份");
                    }
                    BigDecimal afterShares = locked.getShares().subtract(origShares);
                    long costDelta = (origBiz == BIZ_TYPE_REINVEST || origBiz == BIZ_TYPE_MF_YIELD) ? 0L : -origAmt;
                    applyLedger(orig.getCustomerId(), orig.getProductId(), orig.getProductCode(),
                            LEDGER_REVERSE, origShares.negate(), orig.getNav(), origAmt, reverseNo, afterShares);
                    holdingService.applyDelta(locked, origShares.negate(), costDelta);
                    holdingService.deductLotForReversal(orig.getCustomerId(), orig.getProductId(), orig.getConfirmNo(), origShares);
                } else {
                    BigDecimal afterShares = locked.getShares().add(origShares);
                    applyLedger(orig.getCustomerId(), orig.getProductId(), orig.getProductCode(),
                            LEDGER_REVERSE, origShares, orig.getNav(), origAmt, reverseNo, afterShares);
                    holdingService.applyDelta(locked, origShares, origAmt);
                    holdingService.addLot(orig.getCustomerId(), orig.getProductId(), reverseNo, bizDate, origShares);
                }
            }

            if (linkedOrder != null && !OrderStatusEnum.CANCELLED.name().equals(linkedOrder.getStatus())) {
                tradeOrderService.markOrderReversed(linkedOrder.getId(), operator, "TA红冲：" + reason);
                if (origBiz == BIZ_TYPE_PURCHASE && refundCash && linkedOrder.getFundAccountId() != null) {
                    fundAccountService.creditInflow(linkedOrder.getCustomerId(), linkedOrder.getFundAccountId(),
                            "REVERSE_REFUND", linkedOrder.getAmount(), linkedOrder.getOrderNo(), reverseNo,
                            "申购红冲退回本金：" + reason);
                } else if (origBiz == BIZ_TYPE_REDEEM) {
                    settlementService.cancelPendingBillsByOrderId(linkedOrder.getId(), "赎回确认红冲作废：" + reason);
                }
            }

            TaConfirmDO redFlush = new TaConfirmDO();
            redFlush.setConfirmNo(reverseNo);
            redFlush.setOrderId(orig.getOrderId());
            redFlush.setOrderNo(orig.getOrderNo());
            redFlush.setBizType(BIZ_TYPE_REVERSE);
            redFlush.setCustomerId(orig.getCustomerId());
            redFlush.setCustomerName(orig.getCustomerName());
            redFlush.setProductId(product.getId());
            redFlush.setProductCode(product.getProductCode());
            redFlush.setProductName(product.getName());
            redFlush.setApplyDate(orig.getApplyDate());
            redFlush.setConfirmDate(bizDate);
            redFlush.setNav(orig.getNav());
            redFlush.setProductNavId(orig.getProductNavId());
            redFlush.setConfirmShares(addedShares ? origShares.negate() : origShares);
            redFlush.setConfirmAmount(-origAmt);
            redFlush.setFee(orig.getFee() != null ? -orig.getFee() : 0L);
            redFlush.setAppliedFeeRate(orig.getAppliedFeeRate());
            redFlush.setFeeRemark(truncate("红冲[" + orig.getConfirmNo() + "]：" + reason, 120));
            redFlush.setStatus(2);
            redFlush.setOriginConfirmNo(orig.getConfirmNo());
            redFlush.setReverseReason(reason);
            redFlush.setReverseTime(now);
            redFlush.setReverseOperator(operator);
            confirmMapper.insert(redFlush);
            return redFlush;
        });
    }

    @Override
    public TaConfirmDO manualAdjustLedger(Long customerId, Long productId, BigDecimal deltaShares,
                                          Long deltaAmountFen, BigDecimal nav, String reason, String operator) {
        if (deltaShares == null || deltaShares.compareTo(BigDecimal.ZERO) == 0) {
            throw new ServiceException(400, "调账份额变动不能为 0");
        }
        if (!StringUtils.hasText(reason)) {
            throw new ServiceException(400, "请填写人工调账原因");
        }
        customerService.getValidCustomer(customerId);
        productService.getValidProduct(productId);
        approvalPolicyChecker.checkDirectAllowed(ApprovalActionType.TA_REVERSAL_ADJUST,
                deltaAmountFen != null ? Math.abs(deltaAmountFen) : 0L,
                "TA 人工调账已启用双人复核，请提交复核工单审批后生效");
        return requiresNewTx.execute(status -> {
            CustomerDO customer = customerService.getValidCustomer(customerId);
            ProductDO product = productService.getValidProduct(productId);
            HoldingDO locked = holdingService.lockOrCreateHolding(customerId, productId);
            LocalDate bizDate = bizTradingDate();
            BigDecimal useNav = nav != null && nav.compareTo(BigDecimal.ZERO) > 0
                    ? nav : productService.getNavForApplyDate(productId, bizDate);
            if (useNav == null || useNav.compareTo(BigDecimal.ZERO) <= 0) {
                useNav = BigDecimal.ONE;
            }
            BigDecimal scaledDelta = deltaShares.setScale(SHARES_SCALE, RoundingMode.HALF_UP);
            if (scaledDelta.compareTo(BigDecimal.ZERO) < 0) {
                BigDecimal available = locked.getShares()
                        .subtract(locked.getFrozenShares() == null ? BigDecimal.ZERO : locked.getFrozenShares())
                        .max(BigDecimal.ZERO);
                if (available.compareTo(scaledDelta.abs()) < 0) {
                    throw ErrorCodeConstants.HOLDING_INSUFFICIENT.exception(
                            "可用份额 " + available + " 不足以调减 " + scaledDelta.abs() + " 份");
                }
            }

            long amtFen = deltaAmountFen != null ? deltaAmountFen
                    : MoneyUtil.toFen(scaledDelta.multiply(useNav));
            String adjKey = serialService.dateKey("CZ");
            String adjNo = adjKey + serialService.nextFormatted(adjKey, 8);
            BigDecimal afterShares = locked.getShares().add(scaledDelta);

            applyLedger(customerId, productId, product.getProductCode(),
                    LEDGER_REVERSE, scaledDelta, useNav, Math.abs(amtFen), adjNo, afterShares);
            holdingService.applyDelta(locked, scaledDelta, amtFen);
            if (scaledDelta.compareTo(BigDecimal.ZERO) > 0) {
                holdingService.addLot(customerId, productId, adjNo, bizDate, scaledDelta);
            } else {
                holdingService.deductLotForReversal(customerId, productId, null, scaledDelta.abs());
            }

            TaConfirmDO adj = new TaConfirmDO();
            adj.setConfirmNo(adjNo);
            adj.setBizType(BIZ_TYPE_REVERSE);
            adj.setCustomerId(customer.getId());
            adj.setCustomerName(customer.getName());
            adj.setProductId(product.getId());
            adj.setProductCode(product.getProductCode());
            adj.setProductName(product.getName());
            adj.setApplyDate(bizDate);
            adj.setConfirmDate(bizDate);
            adj.setNav(useNav);
            adj.setConfirmShares(scaledDelta);
            adj.setConfirmAmount(amtFen);
            adj.setFee(0L);
            adj.setFeeRemark(truncate("人工调账：" + reason, 120));
            adj.setStatus(2);
            adj.setReverseReason(reason);
            adj.setReverseTime(LocalDateTime.now());
            adj.setReverseOperator(operator);
            confirmMapper.insert(adj);
            return adj;
        });
    }

    @Override
    public Map<String, Object> accrueProductFees(LocalDate accrualDate, Long productId, String operator) {
        LocalDate targetDate = accrualDate != null ? accrualDate : bizTradingDate();
        List<ProductDO> targets = productId != null
                ? List.of(productService.getValidProduct(productId))
                : productService.listActiveProducts();

        int accruedCount = 0;
        int skippedCount = 0;
        long totalMgmtFen = 0L;
        long totalCustFen = 0L;

        for (ProductDO prod : targets) {
            if (Integer.valueOf(2).equals(prod.getStatus())) {
                skippedCount++;
                continue;
            }
            ProductFeeAccrualDO existing = feeAccrualMapper.selectByProductAndDate(prod.getId(), targetDate);
            if (existing != null) {
                skippedCount++;
                continue;
            }
            BigDecimal totalShares = nonNullDec(holdingService.sumProductTotalShares(prod.getId()));
            BigDecimal nav = productService.getNavForApplyDate(prod.getId(), targetDate);
            if (nav == null || nav.compareTo(BigDecimal.ZERO) <= 0) {
                nav = BigDecimal.ONE;
            }
            long aumFen = MoneyUtil.toFen(totalShares.multiply(nav));
            BigDecimal mgmtRate = prod.getFeeManagement() != null ? prod.getFeeManagement() : BigDecimal.ZERO;
            BigDecimal custRate = prod.getFeeCustodian() != null ? prod.getFeeCustodian() : new BigDecimal("0.0020");

            long mgmtFen = calcDailyFeeFen(aumFen, mgmtRate);
            long custFen = calcDailyFeeFen(aumFen, custRate);
            long sumFen = mgmtFen + custFen;

            ProductFeeAccrualDO record = new ProductFeeAccrualDO();
            record.setProductId(prod.getId());
            record.setProductCode(prod.getProductCode());
            record.setProductName(prod.getName());
            record.setAccrualDate(targetDate);
            record.setTotalShares(totalShares);
            record.setNav(nav);
            record.setAumFen(aumFen);
            record.setManagementFeeRate(mgmtRate);
            record.setCustodianFeeRate(custRate);
            record.setManagementFeeFen(mgmtFen);
            record.setCustodianFeeFen(custFen);
            record.setTotalFeeFen(sumFen);
            record.setStatus("ACCRUED");
            record.setRemark("按日持仓净值规模/365计提");
            record.setCreator(operator);
            record.setUpdater(operator);
            feeAccrualMapper.insert(record);

            accruedCount++;
            totalMgmtFen += mgmtFen;
            totalCustFen += custFen;
        }

        Map<String, Object> res = new HashMap<>();
        res.put("accrualDate", targetDate.toString());
        res.put("accruedCount", accruedCount);
        res.put("skippedCount", skippedCount);
        res.put("totalMgmtFeeFen", totalMgmtFen);
        res.put("totalCustodianFeeFen", totalCustFen);
        res.put("totalFeeFen", totalMgmtFen + totalCustFen);
        return res;
    }

    @Override
    public PageResult<ProductFeeAccrualDO> getFeeAccrualPage(Long productId, LocalDate accrualDate, int pageNo, int pageSize) {
        Page<ProductFeeAccrualDO> page = feeAccrualMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<ProductFeeAccrualDO>()
                        .eq(productId != null, ProductFeeAccrualDO::getProductId, productId)
                        .eq(accrualDate != null, ProductFeeAccrualDO::getAccrualDate, accrualDate)
                        .orderByDesc(ProductFeeAccrualDO::getAccrualDate)
                        .orderByDesc(ProductFeeAccrualDO::getId));
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    private long calcDailyFeeFen(long aumFen, BigDecimal annualRate) {
        if (aumFen <= 0 || annualRate == null || annualRate.compareTo(BigDecimal.ZERO) <= 0) {
            return 0L;
        }
        return BigDecimal.valueOf(aumFen)
                .multiply(annualRate)
                .divide(DAYS_PER_YEAR, 0, RoundingMode.HALF_UP)
                .longValue();
    }

    private static BigDecimal nonNullDec(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static long nonNullLong(Long v) {
        return v == null ? 0L : v;
    }

    // ===================== P0-2: 正式净值更正与关联订单差额重算 =====================

    @Override
    public Map<String, Object> previewNavCorrection(Long productId, LocalDate navDate, BigDecimal newNav) {
        if (productId == null || navDate == null || newNav == null || newNav.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ServiceException(400, "请指定产品、净值日期和有效的新单位净值（>0）");
        }
        ProductDO product = productService.getValidProduct(productId);
        ProductNavDO officialNav = requireOfficialNav(productId, navDate);
        List<TaConfirmDO> affected = findActiveConfirmsByOfficialNav(productId, officialNav.getId(), navDate);

        BigDecimal totalShareDelta = BigDecimal.ZERO;
        long totalPayoutDeltaFen = 0L;
        List<Map<String, Object>> items = new ArrayList<>();
        for (TaConfirmDO c : affected) {
            int biz = c.getBizType() == null ? 0 : c.getBizType();
            BigDecimal oldShares = nonNullDec(c.getConfirmShares());
            BigDecimal newShares = oldShares;
            long payoutDeltaFen = 0L;
            String impactType = "NO_CHANGE";
            if (biz == BIZ_TYPE_PURCHASE) {
                long netFen = Math.max(0L, nonNullLong(c.getConfirmAmount()) - nonNullLong(c.getFee()));
                newShares = MoneyUtil.toYuan(netFen).divide(newNav, SHARES_SCALE, RoundingMode.HALF_UP);
                impactType = "PURCHASE_SHARES_DELTA";
            } else if (biz == BIZ_TYPE_REINVEST) {
                long cashFen = Math.max(0L, nonNullLong(c.getConfirmAmount()));
                newShares = MoneyUtil.toYuan(cashFen).divide(newNav, SHARES_SCALE, RoundingMode.HALF_UP);
                impactType = "REINVEST_SHARES_DELTA";
            } else if (biz == BIZ_TYPE_REDEEM) {
                TradeOrderDO order = c.getOrderId() != null ? tradeOrderService.getValidOrder(c.getOrderId()) : null;
                boolean byShares = order != null && order.getRedeemMode() != null && order.getRedeemMode() > 0;
                if (!byShares) {
                    long grossFen = Math.max(0L, nonNullLong(c.getConfirmAmount()) + nonNullLong(c.getFee()));
                    newShares = MoneyUtil.toYuan(grossFen).divide(newNav, SHARES_SCALE, RoundingMode.HALF_UP);
                    impactType = "REDEEM_SHARES_DELTA";
                } else {
                    BigDecimal rate = c.getAppliedFeeRate() != null ? c.getAppliedFeeRate() : BigDecimal.ZERO;
                    long newGross = MoneyUtil.toFen(oldShares.multiply(newNav));
                    FeeCalculator.RedeemBreakdown rb = feeCalculator.calcRedeem(newGross, rate);
                    payoutDeltaFen = rb.payout() - nonNullLong(c.getConfirmAmount());
                    impactType = "REDEEM_PAYOUT_DELTA";
                }
            } else {
                continue;
            }
            BigDecimal holdingShareDelta = (biz == BIZ_TYPE_REDEEM)
                    ? oldShares.subtract(newShares)
                    : newShares.subtract(oldShares);
            totalShareDelta = totalShareDelta.add(holdingShareDelta);
            totalPayoutDeltaFen += payoutDeltaFen;

            if (items.size() < 50) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("confirmNo", c.getConfirmNo());
                row.put("orderNo", c.getOrderNo());
                row.put("customerName", c.getCustomerName());
                row.put("bizType", biz);
                row.put("impactType", impactType);
                row.put("oldShares", oldShares);
                row.put("newShares", newShares);
                row.put("holdingShareDelta", holdingShareDelta);
                row.put("payoutDeltaFen", payoutDeltaFen);
                items.add(row);
            }
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("productId", product.getId());
        res.put("productCode", product.getProductCode());
        res.put("productName", product.getName());
        res.put("navDate", navDate.toString());
        res.put("oldNav", officialNav.getNav());
        res.put("newNav", newNav);
        res.put("oldVersion", officialNav.getVersion() == null ? 1 : officialNav.getVersion());
        res.put("affectedOrderCount", affected.size());
        res.put("totalShareDelta", totalShareDelta);
        res.put("totalPayoutDeltaFen", totalPayoutDeltaFen);
        res.put("items", items);
        return res;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProductNavCorrectionDO executeNavCorrection(Long productId, LocalDate navDate, BigDecimal newNav,
                                                       BigDecimal newAccNav, String reason,
                                                       Long approvalRequestId, String makerUsername,
                                                       String checkerUsername) {
        if (!StringUtils.hasText(reason)) {
            throw new ServiceException(400, "请填写正式净值更正原因");
        }
        if (newNav == null || newNav.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ServiceException(400, "更正后净值必须大于 0");
        }
        ProductDO product = productService.getValidProduct(productId);
        ProductNavDO beforeNav = requireOfficialNav(productId, navDate);
        if (newNav.compareTo(beforeNav.getNav()) == 0) {
            throw new ServiceException(400, "更正后单位净值与原正式净值一致，无需重算");
        }

        int oldVersion = beforeNav.getVersion() == null ? 1 : beforeNav.getVersion();
        BigDecimal oldNav = beforeNav.getNav();
        BigDecimal oldAccNav = beforeNav.getNavAcc();
        BigDecimal resolvedAccNav = newAccNav != null ? newAccNav : newNav;

        // 1. 应用正式净值版本变更（受 NAV_CORRECTION 策略保护）
        ProductNavDO updatedNav = productService.applyApprovedNavCorrection(
                productId, navDate, newNav, resolvedAccNav, reason, checkerUsername);

        String ncKey = serialService.dateKey("NC");
        String correctionNo = ncKey + serialService.nextFormatted(ncKey, 6);

        // 2. 重算所有受影响有效确认记录及持仓/台账/资金
        List<TaConfirmDO> affected = findActiveConfirmsByOfficialNav(productId, beforeNav.getId(), navDate);
        BigDecimal totalShareDelta = BigDecimal.ZERO;
        long totalPayoutDeltaFen = 0L;
        int recalculatedCount = 0;
        List<Map<String, Object>> details = new ArrayList<>();

        for (TaConfirmDO c : affected) {
            int biz = c.getBizType() == null ? 0 : c.getBizType();
            if (biz != BIZ_TYPE_PURCHASE && biz != BIZ_TYPE_REDEEM && biz != BIZ_TYPE_REINVEST) {
                continue;
            }
            TradeOrderDO linkedOrder = c.getOrderId() != null ? tradeOrderService.getValidOrder(c.getOrderId()) : null;
            BigDecimal oldShares = nonNullDec(c.getConfirmShares());
            long oldConfirmAmt = nonNullLong(c.getConfirmAmount());
            long oldFee = nonNullLong(c.getFee());

            BigDecimal newShares = oldShares;
            BigDecimal holdingShareDelta = BigDecimal.ZERO;
            long payoutDeltaFen = 0L;
            long newConfirmAmt = oldConfirmAmt;
            long newFee = oldFee;
            String settlementAction = "NONE";

            if (biz == BIZ_TYPE_PURCHASE) {
                long netFen = Math.max(0L, oldConfirmAmt - oldFee);
                newShares = MoneyUtil.toYuan(netFen).divide(newNav, SHARES_SCALE, RoundingMode.HALF_UP);
                holdingShareDelta = newShares.subtract(oldShares);
                boolean unregistered = linkedOrder != null && OrderStatusEnum.CONFIRMED.name().equals(linkedOrder.getStatus());
                if (!unregistered && holdingShareDelta.compareTo(BigDecimal.ZERO) != 0) {
                    applyHoldingShareCorrection(c.getCustomerId(), product.getId(), product.getProductCode(),
                            c.getConfirmNo(), navDate, correctionNo, newNav, holdingShareDelta);
                }
                if (linkedOrder != null) {
                    tradeOrderService.updateConfirmInfo(linkedOrder.getId(), newShares, newNav, oldFee,
                            c.getAppliedFeeRate(), truncate("净值更正(" + correctionNo + ")", 120));
                }
            } else if (biz == BIZ_TYPE_REINVEST) {
                newShares = MoneyUtil.toYuan(Math.max(0L, oldConfirmAmt)).divide(newNav, SHARES_SCALE, RoundingMode.HALF_UP);
                holdingShareDelta = newShares.subtract(oldShares);
                if (holdingShareDelta.compareTo(BigDecimal.ZERO) != 0) {
                    applyHoldingShareCorrection(c.getCustomerId(), product.getId(), product.getProductCode(),
                            c.getConfirmNo(), navDate, correctionNo, newNav, holdingShareDelta);
                }
            } else {
                // BIZ_TYPE_REDEEM
                boolean byShares = linkedOrder != null && linkedOrder.getRedeemMode() != null && linkedOrder.getRedeemMode() > 0;
                if (!byShares) {
                    long grossFen = Math.max(0L, oldConfirmAmt + oldFee);
                    newShares = MoneyUtil.toYuan(grossFen).divide(newNav, SHARES_SCALE, RoundingMode.HALF_UP);
                    // 赎回扣减份额减少 = 退回持仓正差额；赎回扣减份额增加 = 追加扣减持仓负差额
                    holdingShareDelta = oldShares.subtract(newShares);
                    if (holdingShareDelta.compareTo(BigDecimal.ZERO) != 0) {
                        applyHoldingShareCorrection(c.getCustomerId(), product.getId(), product.getProductCode(),
                                c.getConfirmNo(), navDate, correctionNo, newNav, holdingShareDelta);
                    }
                    if (linkedOrder != null) {
                        tradeOrderService.updateConfirmInfo(linkedOrder.getId(), newShares, newNav, oldFee,
                                c.getAppliedFeeRate(), truncate("净值更正(" + correctionNo + ")", 120));
                    }
                } else {
                    BigDecimal rate = c.getAppliedFeeRate() != null ? c.getAppliedFeeRate() : BigDecimal.ZERO;
                    long newGross = MoneyUtil.toFen(oldShares.multiply(newNav));
                    FeeCalculator.RedeemBreakdown rb = feeCalculator.calcRedeem(newGross, rate);
                    newFee = rb.fee();
                    newConfirmAmt = rb.payout();
                    payoutDeltaFen = newConfirmAmt - oldConfirmAmt;

                    if (linkedOrder != null) {
                        tradeOrderService.updateConfirmInfo(linkedOrder.getId(), oldShares, newNav, newFee,
                                c.getAppliedFeeRate(), truncate("净值更正(" + correctionNo + ")", 120));
                        tradeOrderService.updateOrderAmount(linkedOrder.getId(), newConfirmAmt);
                        if (payoutDeltaFen != 0L) {
                            SettlementBillDO bill = settlementService.getRedeemBillByOrderId(linkedOrder.getId());
                            if (bill != null) {
                                if ("PROCESSING".equals(bill.getStatus()) || "TRANSFERRED".equals(bill.getStatus())) {
                                    throw new ServiceException(409,
                                            "订单 " + linkedOrder.getOrderNo() + " 关联返款单在途划款中，请先完成银行回调/退票后再更正净值");
                                } else if ("PENDING".equals(bill.getStatus())) {
                                    settlementService.adjustPendingRedeemBillAmount(linkedOrder.getId(), newConfirmAmt,
                                            truncate("净值更正(" + correctionNo + ")：" + reason, 180));
                                    settlementAction = "BILL_PENDING_UPDATED";
                                } else if ("COMPLETED".equals(bill.getStatus())) {
                                    if (payoutDeltaFen > 0L) {
                                        fundAccountService.creditInflow(linkedOrder.getCustomerId(),
                                                linkedOrder.getFundAccountId(), "NAV_CORRECTION_SUPPLEMENT",
                                                payoutDeltaFen, linkedOrder.getOrderNo(), correctionNo,
                                                "正式净值更正补发赎回差额：" + reason);
                                        settlementAction = "FUND_SUPPLEMENTED";
                                    } else {
                                        fundAccountService.clawbackForNavCorrection(linkedOrder.getCustomerId(),
                                                linkedOrder.getFundAccountId(), -payoutDeltaFen,
                                                linkedOrder.getOrderNo(), correctionNo,
                                                "正式净值更正回扣多发赎回款：" + reason);
                                        settlementAction = "FUND_CLAWED_BACK";
                                    }
                                }
                            }
                        }
                    }
                }
            }

            confirmMapper.update(null, new LambdaUpdateWrapper<TaConfirmDO>()
                    .eq(TaConfirmDO::getId, c.getId())
                    .set(TaConfirmDO::getNav, newNav)
                    .set(TaConfirmDO::getConfirmShares, newShares)
                    .set(TaConfirmDO::getConfirmAmount, newConfirmAmt)
                    .set(TaConfirmDO::getFee, newFee)
                    .set(TaConfirmDO::getFeeRemark, truncate("净值更正[" + correctionNo + "]：" + reason, 120))
                    .set(TaConfirmDO::getUpdater, checkerUsername));

            totalShareDelta = totalShareDelta.add(holdingShareDelta);
            totalPayoutDeltaFen += payoutDeltaFen;
            recalculatedCount++;

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("confirmNo", c.getConfirmNo());
            item.put("orderNo", c.getOrderNo());
            item.put("bizType", biz);
            item.put("oldShares", oldShares);
            item.put("newShares", newShares);
            item.put("holdingShareDelta", holdingShareDelta);
            item.put("oldConfirmAmount", oldConfirmAmt);
            item.put("newConfirmAmount", newConfirmAmt);
            item.put("payoutDeltaFen", payoutDeltaFen);
            item.put("settlementAction", settlementAction);
            details.add(item);
        }

        ProductNavCorrectionDO record = new ProductNavCorrectionDO();
        record.setCorrectionNo(correctionNo);
        record.setProductId(product.getId());
        record.setProductCode(product.getProductCode());
        record.setProductName(product.getName());
        record.setNavDate(navDate);
        record.setProductNavId(updatedNav.getId());
        record.setOldNav(oldNav);
        record.setNewNav(newNav);
        record.setOldAccNav(oldAccNav);
        record.setNewAccNav(resolvedAccNav);
        record.setOldVersion(oldVersion);
        record.setNewVersion(updatedNav.getVersion());
        record.setReason(reason);
        record.setApprovalRequestId(approvalRequestId);
        record.setAffectedOrderCount(recalculatedCount);
        record.setTotalShareDelta(totalShareDelta);
        record.setTotalPayoutDeltaFen(totalPayoutDeltaFen);
        try {
            record.setDetailJson(jsonMapper.writeValueAsString(details));
        } catch (Exception ex) {
            record.setDetailJson("[]");
        }
        record.setMakerUsername(makerUsername != null ? makerUsername : "");
        record.setCheckerUsername(checkerUsername != null ? checkerUsername : "");
        record.setCreator(checkerUsername);
        record.setUpdater(checkerUsername);
        navCorrectionMapper.insert(record);
        return record;
    }

    @Override
    public PageResult<ProductNavCorrectionDO> getNavCorrectionPage(Long productId, int pageNo, int pageSize) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        LambdaQueryWrapper<ProductNavCorrectionDO> qw = new LambdaQueryWrapper<ProductNavCorrectionDO>()
                .eq(productId != null, ProductNavCorrectionDO::getProductId, productId)
                .orderByDesc(ProductNavCorrectionDO::getId);
        if (!scope.isAllOrg()) {
            qw.inSql(ProductNavCorrectionDO::getProductId,
                    "SELECT id FROM product WHERE deleted = 0 AND org_code = '" + scope.getOrgCode().replace("'", "") + "'");
        }
        if (scope.isProductTypeRestricted()) {
            String ptList = scope.getAllowedProductTypes().stream().map(String::valueOf).collect(Collectors.joining(","));
            qw.inSql(ProductNavCorrectionDO::getProductId,
                    "SELECT id FROM product WHERE deleted = 0 AND type IN (" + ptList + ")");
        }
        Page<ProductNavCorrectionDO> page = navCorrectionMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    private void applyHoldingShareCorrection(Long customerId, Long productId, String productCode,
                                             String origConfirmNo, LocalDate navDate,
                                             String correctionNo, BigDecimal newNav, BigDecimal holdingShareDelta) {
        HoldingDO locked = holdingService.lockOrCreateHolding(customerId, productId);
        if (holdingShareDelta.compareTo(BigDecimal.ZERO) < 0) {
            BigDecimal available = locked.getShares()
                    .subtract(locked.getFrozenShares() == null ? BigDecimal.ZERO : locked.getFrozenShares())
                    .max(BigDecimal.ZERO);
            if (available.compareTo(holdingShareDelta.abs()) < 0) {
                throw ErrorCodeConstants.HOLDING_INSUFFICIENT.exception(
                        "客户可用份额 " + available + " 不足以扣减净值更正差额 " + holdingShareDelta.abs());
            }
        }
        BigDecimal afterShares = locked.getShares().add(holdingShareDelta);
        applyLedger(customerId, productId, productCode, LEDGER_REVERSE,
                holdingShareDelta, newNav, 0L, correctionNo, afterShares);
        holdingService.applyDelta(locked, holdingShareDelta, 0L);
        if (holdingShareDelta.compareTo(BigDecimal.ZERO) > 0) {
            holdingService.addLot(customerId, productId, correctionNo, navDate, holdingShareDelta);
        } else {
            holdingService.deductLotForReversal(customerId, productId, origConfirmNo, holdingShareDelta.abs());
        }
    }

    private List<TaConfirmDO> findActiveConfirmsByOfficialNav(Long productId, Long officialNavId, LocalDate navDate) {
        return confirmMapper.selectList(new LambdaQueryWrapper<TaConfirmDO>()
                .eq(TaConfirmDO::getProductId, productId)
                .eq(TaConfirmDO::getStatus, 0)
                .and(w -> w.eq(TaConfirmDO::getProductNavId, officialNavId)
                        .or(sub -> sub.isNull(TaConfirmDO::getProductNavId).eq(TaConfirmDO::getApplyDate, navDate)))
                .orderByAsc(TaConfirmDO::getId));
    }
}
