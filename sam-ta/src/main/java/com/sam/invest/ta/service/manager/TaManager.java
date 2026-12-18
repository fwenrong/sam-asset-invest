package com.sam.invest.ta.service.manager;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.sam.invest.common.exception.ServiceException;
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
import com.sam.invest.product.service.ProductService;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.service.SettlementService;
import com.sam.invest.ta.dal.dataobject.HugeRedeemDecisionDO;
import com.sam.invest.ta.dal.dataobject.MoneyFundAccrualDO;
import com.sam.invest.ta.dal.dataobject.ProductFeeAccrualDO;
import com.sam.invest.ta.dal.dataobject.ProductNavCorrectionDO;
import com.sam.invest.ta.dal.dataobject.ShareLedgerEntryDO;
import com.sam.invest.ta.dal.dataobject.TaConfirmDO;
import com.sam.invest.ta.dal.mysql.HugeRedeemDecisionMapper;
import com.sam.invest.ta.dal.mysql.MoneyFundAccrualMapper;
import com.sam.invest.ta.dal.mysql.ProductFeeAccrualMapper;
import com.sam.invest.ta.dal.mysql.ProductNavCorrectionMapper;
import com.sam.invest.ta.dal.mysql.ShareLedgerEntryMapper;
import com.sam.invest.ta.dal.mysql.TaConfirmMapper;
import com.sam.invest.ta.enums.ErrorCodeConstants;
import com.sam.invest.ta.service.TaService.OfdConfirmation;
import com.sam.invest.trade.controller.vo.OrderCancelReqVO;
import com.sam.invest.trade.dal.dataobject.FundSwitchOrderDO;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.enums.OrderActionEnum;
import com.sam.invest.trade.enums.OrderStatusEnum;
import com.sam.invest.trade.service.FeeCalculator;
import com.sam.invest.trade.service.FundSwitchService;
import com.sam.invest.trade.service.TradeOrderService;
import com.sam.invest.trade.service.port.TradeFastRedeemPort;
import com.sam.invest.trade.service.port.TradeHoldingPort;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * TA 份额登记与清算确认原子事务 Manager：
 * 所有交易日历（Redis）与前置路由均在 Service 事务外完成，本类仅承担最小原子 DB 事务提交（含单笔 REQUIRES_NEW 隔离）。
 */
@Component
@RequiredArgsConstructor
public class TaManager {

    private static final int SHARES_SCALE = 2;
    private static final int BIZ_TYPE_PURCHASE = 0;
    private static final int BIZ_TYPE_REDEEM = 1;
    private static final int BIZ_TYPE_REINVEST = 2;
    private static final int BIZ_TYPE_SWITCH_OUT = 4;
    private static final int BIZ_TYPE_SWITCH_IN = 5;
    private static final int BIZ_TYPE_MF_YIELD = 6;
    private static final int BIZ_TYPE_FAST_REDEEM = 7;
    private static final int BIZ_TYPE_REVERSE = 8;
    private static final int BIZ_TYPE_LIQUIDATE = 9;

    private static final int LEDGER_PURCHASE = 0;
    private static final int LEDGER_REDEEM = 1;
    private static final int LEDGER_REINVEST = 2;
    private static final int LEDGER_SWITCH_OUT = 4;
    private static final int LEDGER_SWITCH_IN = 5;
    private static final int LEDGER_MF_YIELD = 6;
    private static final int LEDGER_REVERSE = 8;
    private static final int LEDGER_LIQUIDATE = 9;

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
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    public record ConfirmResult(TaConfirmDO confirm, TradeOrderDO order) {
    }

    public record RegisterResult(TaConfirmDO confirm, TradeOrderDO order) {
    }

    @Transactional(rollbackFor = Exception.class)
    public TradeFastRedeemPort.FastRedeemOutcome executeFastRedeemAtomically(TradeOrderDO order, ProductDO product,
                                                                               Long fundAccountId, BigDecimal shares,
                                                                               BigDecimal nav, long amountFen,
                                                                               LocalDate applyDate, String confirmNo) {
        productService.consumeQuickRedeemPool(product.getId(), amountFen);

        HoldingDO locked = holdingService.lockOrCreateHolding(order.getCustomerId(), product.getId());
        BigDecimal frozen = locked.getFrozenShares() == null ? BigDecimal.ZERO : locked.getFrozenShares();
        BigDecimal available = locked.getShares().subtract(frozen).max(BigDecimal.ZERO);
        if (available.compareTo(shares) < 0) {
            throw new ServiceException(400, "可用份额不足，无法完成 T+0 快速赎回");
        }
        holdingService.calcOrConsumeRedeemLots(product, order.getCustomerId(), amountFen, shares, applyDate, true);

        BigDecimal carriedYield = settleUnpaidYieldOnFullRedeem(locked, product, shares, applyDate);
        BigDecimal totalRedeemShares = shares.add(carriedYield);
        // 须在未付收益结转(applyDelta 加入 unpaidFen 到 costAmount)之后再扣减成本，确保全额清仓后 costAmount 归零
        long costDeduct = calcProportionalCostDeduct(locked, totalRedeemShares);
        long unpaidFen = MoneyUtil.toFen(carriedYield);
        long totalAmountFen = amountFen + unpaidFen;
        BigDecimal afterShares = locked.getShares().subtract(totalRedeemShares);

        ShareLedgerEntryDO ledger = new ShareLedgerEntryDO();
        ledger.setCustomerId(order.getCustomerId());
        ledger.setProductId(product.getId());
        ledger.setProductCode(product.getProductCode());
        ledger.setBizType(BIZ_TYPE_FAST_REDEEM);
        ledger.setConfirmNo(confirmNo);
        ledger.setBizDate(applyDate);
        ledger.setChangeShares(totalRedeemShares.negate());
        ledger.setNav(nav);
        ledger.setAmount(totalAmountFen);
        ledger.setAfterShares(afterShares);
        ledgerMapper.insert(ledger);

        holdingService.applyDelta(locked, totalRedeemShares.negate(), -costDeduct);

        TaConfirmDO confirm = new TaConfirmDO();
        confirm.setConfirmNo(confirmNo);
        confirm.setOrderId(order.getId());
        confirm.setOrderNo(order.getOrderNo());
        confirm.setBizType(BIZ_TYPE_FAST_REDEEM);
        confirm.setCustomerId(order.getCustomerId());
        confirm.setCustomerName(order.getCustomerName());
        confirm.setProductId(product.getId());
        confirm.setProductCode(product.getProductCode());
        confirm.setProductName(product.getName());
        confirm.setApplyDate(applyDate);
        confirm.setConfirmDate(applyDate);
        confirm.setNav(nav);
        confirm.setConfirmShares(totalRedeemShares);
        confirm.setConfirmAmount(totalAmountFen);
        confirm.setFee(0L);
        confirm.setAppliedFeeRate(BigDecimal.ZERO);
        confirm.setFeeRemark(carriedYield.compareTo(BigDecimal.ZERO) > 0
                ? "货币基金T+0快速赎回零费用实时到账（含全额赎回结转未付收益" + carriedYield + "份）"
                : "货币基金T+0快速赎回零费用实时到账");
        confirm.setStatus(0);
        confirmMapper.insert(confirm);

        fundAccountService.creditInflow(order.getCustomerId(), fundAccountId, "FAST_REDEEM_INFLOW",
                totalAmountFen, order.getOrderNo(), confirmNo, "货币基金T+0快速赎回实时到账");

        return new TradeFastRedeemPort.FastRedeemOutcome(confirmNo, nav, totalRedeemShares, totalAmountFen);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public ConfirmResult confirmOrderNewTx(Long orderId, String operator, LocalDate bizDate) {
        return confirmOrderInternal(orderId, operator, bizDate);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void confirmFromOfdNewTx(Long orderId, OfdConfirmation report, String operator, LocalDate bizDate) {
        TradeOrderDO order = tradeOrderService.getValidOrder(orderId);
        boolean purchase = order.getBizType() == BIZ_TYPE_PURCHASE;
        boolean canConfirm = (purchase ? OrderStatusEnum.PAID : OrderStatusEnum.SUBMIT).name().equals(order.getStatus());
        boolean needsRegistration = purchase && (canConfirm || OrderStatusEnum.CONFIRMED.name().equals(order.getStatus()));
        if (needsRegistration) {
            holdingService.lockOrCreateHolding(order.getCustomerId(), order.getProductId());
        }
        TaConfirmDO result = canConfirm ? confirmOrderInternal(orderId, operator, bizDate).confirm() : confirmMapper.selectByOrderId(orderId);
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
            registerPurchaseInternal(orderId, operator, bizDate);
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public RegisterResult registerPurchaseNewTx(Long orderId, String operator, LocalDate bizDate) {
        return registerPurchaseInternal(orderId, operator, bizDate);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public TaConfirmDO confirmSwitchNewTx(Long switchId, String operator, LocalDate confirmDate) {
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

        long costDeduct = calcProportionalCostDeduct(fromHolding, outShares);
        BigDecimal fromAfterShares = fromHolding.getShares().subtract(outShares);
        String outConfirmNo = nextConfirmNo();
        applyLedger(sw.getCustomerId(), fromProduct.getId(), fromProduct.getProductCode(),
                LEDGER_SWITCH_OUT, outShares.negate(), fromNav, outAmount, outConfirmNo, fromAfterShares, confirmDate);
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

        BigDecimal toAfterShares = toHolding.getShares().add(inShares);
        String inConfirmNo = nextConfirmNo();
        applyLedger(sw.getCustomerId(), toProduct.getId(), toProduct.getProductCode(),
                LEDGER_SWITCH_IN, inShares, toNav, inBd.netAmount(), inConfirmNo, toAfterShares, confirmDate);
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

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public String reinvestForDividendNewTx(Long planId, String planNo, Long customerId, String customerName,
                                           Long productId, Long reinvestAmount, BigDecimal reinvestNav, LocalDate bizDate) {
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
        confirm.setConfirmDate(bizDate);
        confirm.setNav(reinvestNav);
        confirm.setConfirmShares(shares);
        confirm.setConfirmAmount(reinvestAmount);
        confirm.setFee(0L);
        confirm.setStatus(0);
        confirmMapper.insert(confirm);

        BigDecimal afterShares = locked.getShares().add(shares);
        applyLedger(customerId, productId, product.getProductCode(),
                LEDGER_REINVEST, shares, reinvestNav, reinvestAmount, confirmNo, afterShares, bizDate);
        holdingService.applyDelta(locked, shares, 0L);
        holdingService.addLot(customerId, productId, confirmNo, confirm.getConfirmDate(), shares);
        return confirmNo;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public BigDecimal establishIpoSingleOrderNewTx(Long orderId, ProductDO product, LocalDate estDate,
                                                  BigDecimal interestRate, BigDecimal parNav, String operator) {
        TradeOrderDO fresh = tradeOrderService.getValidOrder(orderId);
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

        HoldingDO locked = holdingService.lockOrCreateHolding(fresh.getCustomerId(), product.getId());
        tradeOrderService.advanceStatus(fresh.getId(), OrderActionEnum.SHARE_CONFIRM, operator, "募集成立按面值确认");
        tradeOrderService.advanceStatus(fresh.getId(), OrderActionEnum.REGISTER, operator, "募集成立份额登记");
        String feeNote = "募集成立面值1.0000折算（含募集期利息 ¥" + MoneyUtil.toYuanPlain(interestFen) + "）";
        tradeOrderService.updateConfirmInfo(fresh.getId(), shares, parNav, bd.fee(), rateMatch.rate(),
                truncate(feeNote, 120));

        String confirmNo = nextConfirmNo();
        TaConfirmDO confirm = new TaConfirmDO();
        confirm.setConfirmNo(confirmNo);
        confirm.setOrderId(fresh.getId());
        confirm.setOrderNo(fresh.getOrderNo());
        confirm.setBizType(BIZ_TYPE_PURCHASE);
        confirm.setCustomerId(fresh.getCustomerId());
        confirm.setCustomerName(fresh.getCustomerName());
        confirm.setProductId(product.getId());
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
        applyLedger(fresh.getCustomerId(), product.getId(), product.getProductCode(),
                LEDGER_PURCHASE, shares, parNav, totalNetFen, confirmNo, afterShares, estDate);
        holdingService.applyDelta(locked, shares, totalNetFen);
        holdingService.addLot(fresh.getCustomerId(), product.getId(), confirmNo, estDate, shares);
        return shares;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void hugeRedeemDeferOrderNewTx(Long orderId, LocalDate nextTradeDate, LocalDate nextConfirmDate,
                                          String operator, String remark) {
        tradeOrderService.markOrderHugeDeferred(orderId, nextTradeDate, nextConfirmDate, 1, operator, remark);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void hugeRedeemCancelOrderNewTx(Long orderId, String reason) {
        OrderCancelReqVO c = new OrderCancelReqVO();
        c.setId(orderId);
        c.setReason(reason);
        tradeOrderService.cancelOrder(c);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void hugeRedeemProrataConfirmNewTx(TradeOrderDO order, ProductDO product, ProductNavDO officialNav,
                                              LocalDate targetDate, LocalDate nextTradeDate,
                                              BigDecimal partShares, BigDecimal remainShares, BigDecimal origShares,
                                              boolean cancelRemain, BigDecimal ratioUsed, String operator) {
        BigDecimal confirmNav = officialNav.getNav();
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
        confirm.setProductId(product.getId());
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
        applyLedger(order.getCustomerId(), product.getId(), product.getProductCode(),
                LEDGER_REDEEM, partShares.negate(), confirmNav, grossFen, confirmNo, afterShares, targetDate);
        long costDeduct = calcProportionalCostDeduct(locked, partShares);

        if (remainShares.compareTo(BigDecimal.ZERO) > 0 && !cancelRemain) {
            holdingService.applyDeltaAndUnfreeze(locked, partShares.negate(), -costDeduct, partShares);
            tradeOrderService.splitDeferredRedeemOrder(order, remainShares, nextTradeDate, operator);
        } else {
            holdingService.applyDeltaAndUnfreeze(locked, partShares.negate(), -costDeduct, origShares);
        }
        tradeOrderService.updateConfirmInfo(order.getId(), partShares, confirmNav, feeEst.feeFen(),
                feeEst.effectiveRate(), truncate("巨额按比例确认（" + ratioUsed + "）", 120));
        tradeOrderService.updateOrderAmount(order.getId(), feeEst.payoutFen());
        settlementService.createRedeemBill(order.getId(), null);
    }

    @Transactional(rollbackFor = Exception.class)
    public HugeRedeemDecisionDO saveHugeRedeemDecisionAtomically(HugeRedeemDecisionDO decision, boolean isUpdate) {
        if (isUpdate) {
            hugeRedeemDecisionMapper.updateById(decision);
        } else {
            hugeRedeemDecisionMapper.insert(decision);
        }
        return decision;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public BigDecimal settleMoneyFundYieldSingleNewTx(ProductDO product, Long customerId,
                                                      LocalDate targetDate, BigDecimal profit10k, BigDecimal parNav) {
        Long productId = product.getId();
        if (moneyFundAccrualMapper.selectByProductCustomerDate(productId, customerId, targetDate) != null) {
            return null;
        }
        HoldingDO locked = holdingService.lockOrCreateHolding(customerId, productId);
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
        applyLedger(customerId, productId, product.getProductCode(),
                LEDGER_MF_YIELD, gain, parNav, gainFen, confirmNo, afterShares, targetDate);
        holdingService.applyDelta(locked, gain, gainFen);
        holdingService.addLot(customerId, productId, confirmNo, targetDate, gain);

        MoneyFundAccrualDO acc = new MoneyFundAccrualDO();
        acc.setProductId(productId);
        acc.setCustomerId(customerId);
        acc.setAccrualDate(targetDate);
        acc.setHoldingShares(sharesBefore);
        acc.setProfit10k(profit10k);
        acc.setSharesGain(gain);
        acc.setAccrualMode("DAILY_CARRY");
        acc.setSettledFlag(1);
        acc.setLedgerNo(confirmNo);
        moneyFundAccrualMapper.insert(acc);
        return gain;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public BigDecimal accrueMoneyFundUnpaidSingleNewTx(ProductDO product, Long customerId,
                                                         LocalDate targetDate, BigDecimal profit10k) {
        Long productId = product.getId();
        if (moneyFundAccrualMapper.selectByProductCustomerDateAndMode(
                productId, customerId, targetDate, "UNPAID_ACCRUE") != null) {
            return null;
        }
        HoldingDO locked = holdingService.lockOrCreateHolding(customerId, productId);
        BigDecimal sharesBefore = locked.getShares();
        if (sharesBefore.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal gain = sharesBefore.multiply(profit10k)
                .divide(BigDecimal.valueOf(10000), SHARES_SCALE, RoundingMode.HALF_UP);
        if (gain.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO;
        }
        holdingService.addUnpaidYield(locked, gain);

        MoneyFundAccrualDO acc = new MoneyFundAccrualDO();
        acc.setProductId(productId);
        acc.setCustomerId(customerId);
        acc.setAccrualDate(targetDate);
        acc.setHoldingShares(sharesBefore);
        acc.setProfit10k(profit10k);
        acc.setSharesGain(gain);
        acc.setAccrualMode("UNPAID_ACCRUE");
        acc.setSettledFlag(0);
        acc.setLedgerNo(null);
        moneyFundAccrualMapper.insert(acc);
        return gain;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public BigDecimal carryForwardMoneyFundSingleNewTx(ProductDO product, Long customerId,
                                                       LocalDate carryDate, String mode) {
        Long productId = product.getId();
        HoldingDO locked = holdingService.lockOrCreateHolding(customerId, productId);
        BigDecimal unpaid = locked.getUnpaidYield();
        if (unpaid == null || unpaid.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO;
        }
        if (moneyFundAccrualMapper.selectByProductCustomerDateAndMode(productId, customerId, carryDate, mode) != null) {
            return null;
        }
        BigDecimal sharesBefore = locked.getShares();
        long gainFen = MoneyUtil.toFen(unpaid);
        String confirmNo = nextConfirmNo();
        BigDecimal afterShares = sharesBefore.add(unpaid);
        applyLedger(customerId, productId, product.getProductCode(),
                LEDGER_MF_YIELD, unpaid, BigDecimal.ONE, gainFen, confirmNo, afterShares, carryDate);
        holdingService.applyDelta(locked, unpaid, gainFen);
        holdingService.addLot(customerId, productId, confirmNo, carryDate, unpaid);
        holdingService.clearUnpaidYield(locked);

        TaConfirmDO confirm = new TaConfirmDO();
        confirm.setConfirmNo(confirmNo);
        confirm.setBizType(BIZ_TYPE_MF_YIELD);
        confirm.setCustomerId(customerId);
        confirm.setCustomerName(String.valueOf(customerId));
        confirm.setProductId(productId);
        confirm.setProductCode(product.getProductCode());
        confirm.setProductName(product.getName());
        confirm.setApplyDate(carryDate);
        confirm.setConfirmDate(carryDate);
        confirm.setNav(BigDecimal.ONE);
        confirm.setConfirmShares(unpaid);
        confirm.setConfirmAmount(gainFen);
        confirm.setFee(0L);
        confirm.setAppliedFeeRate(BigDecimal.ZERO);
        confirm.setFeeRemark("货币基金月度自动结转未付收益");
        confirm.setStatus(0);
        confirmMapper.insert(confirm);

        moneyFundAccrualMapper.update(null, new LambdaUpdateWrapper<MoneyFundAccrualDO>()
                .eq(MoneyFundAccrualDO::getProductId, productId)
                .eq(MoneyFundAccrualDO::getCustomerId, customerId)
                .eq(MoneyFundAccrualDO::getAccrualMode, "UNPAID_ACCRUE")
                .eq(MoneyFundAccrualDO::getSettledFlag, 0)
                .le(MoneyFundAccrualDO::getAccrualDate, carryDate)
                .set(MoneyFundAccrualDO::getSettledFlag, 1)
                .set(MoneyFundAccrualDO::getLedgerNo, confirmNo));

        MoneyFundAccrualDO acc = new MoneyFundAccrualDO();
        acc.setProductId(productId);
        acc.setCustomerId(customerId);
        acc.setAccrualDate(carryDate);
        acc.setHoldingShares(sharesBefore);
        acc.setProfit10k(product.getProfit10k() != null ? product.getProfit10k() : BigDecimal.ZERO);
        acc.setSharesGain(unpaid);
        acc.setAccrualMode(mode);
        acc.setSettledFlag(1);
        acc.setLedgerNo(confirmNo);
        moneyFundAccrualMapper.insert(acc);
        return unpaid;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public TaConfirmDO reverseConfirmNewTx(Long confirmId, String reason, boolean refundCash,
                                           String operator, LocalDate bizDate) {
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
                        LEDGER_REVERSE, origShares.negate(), orig.getNav(), origAmt, reverseNo, afterShares, bizDate);
                holdingService.applyDelta(locked, origShares.negate(), costDelta);
                holdingService.deductLotForReversal(orig.getCustomerId(), orig.getProductId(), orig.getConfirmNo(), origShares);
            } else {
                BigDecimal afterShares = locked.getShares().add(origShares);
                applyLedger(orig.getCustomerId(), orig.getProductId(), orig.getProductCode(),
                        LEDGER_REVERSE, origShares, orig.getNav(), origAmt, reverseNo, afterShares, bizDate);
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
            } else if (origBiz == BIZ_TYPE_FAST_REDEEM) {
                if (!refundCash) {
                    throw new ServiceException(400, "T+0 快速赎回已实时入账客户资金账户，红冲恢复份额必须同步扣回入账资金");
                }
                fundAccountService.clawbackForNavCorrection(linkedOrder.getCustomerId(),
                        linkedOrder.getFundAccountId(), origAmt, linkedOrder.getOrderNo(),
                        reverseNo, "T+0快赎红冲扣回资金：" + reason);
            }
        } else if (origBiz == BIZ_TYPE_FAST_REDEEM) {
            if (!refundCash) {
                throw new ServiceException(400, "T+0 快速赎回已实时入账客户资金账户，红冲恢复份额必须同步扣回入账资金");
            }
            fundAccountService.clawbackForNavCorrection(orig.getCustomerId(), null, origAmt,
                    orig.getOrderNo(), reverseNo, "T+0快赎红冲扣回资金：" + reason);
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
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public TaConfirmDO manualAdjustLedgerNewTx(Long customerId, Long productId, BigDecimal deltaShares,
                                               Long deltaAmountFen, BigDecimal useNav,
                                               String reason, String operator, LocalDate bizDate) {
        CustomerDO customer = customerService.getValidCustomer(customerId);
        ProductDO product = productService.getValidProduct(productId);
        HoldingDO locked = holdingService.lockOrCreateHolding(customerId, productId);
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
                LEDGER_REVERSE, scaledDelta, useNav, Math.abs(amtFen), adjNo, afterShares, bizDate);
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
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public boolean insertFeeAccrualNewTx(ProductFeeAccrualDO record) {
        try {
            feeAccrualMapper.insert(record);
            return true;
        } catch (DuplicateKeyException ex) {
            return false;
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public int bindFeeSettlementBillAtomically(List<Long> accrualIds, String billNo, String operator) {
        if (accrualIds == null || accrualIds.isEmpty()) {
            return 0;
        }
        return feeAccrualMapper.update(null, new LambdaUpdateWrapper<ProductFeeAccrualDO>()
                .in(ProductFeeAccrualDO::getId, accrualIds)
                .eq(ProductFeeAccrualDO::getStatus, "ACCRUED")
                .set(ProductFeeAccrualDO::getStatus, "PAYING")
                .set(ProductFeeAccrualDO::getSettlementBillNo, billNo)
                .set(ProductFeeAccrualDO::getUpdater, operator));
    }

    @Transactional(rollbackFor = Exception.class)
    public int markFeeAccrualsSettledAtomically(String billNo, String operator) {
        if (!org.springframework.util.StringUtils.hasText(billNo)) {
            return 0;
        }
        return feeAccrualMapper.update(null, new LambdaUpdateWrapper<ProductFeeAccrualDO>()
                .eq(ProductFeeAccrualDO::getSettlementBillNo, billNo.trim())
                .in(ProductFeeAccrualDO::getStatus, "ACCRUED", "PAYING")
                .set(ProductFeeAccrualDO::getStatus, "SETTLED")
                .set(ProductFeeAccrualDO::getSettledTime, LocalDateTime.now())
                .set(ProductFeeAccrualDO::getUpdater, operator));
    }

    @Transactional(rollbackFor = Exception.class)
    public int revertFeeAccrualsFromBounceAtomically(String billNo, String operator) {
        if (!org.springframework.util.StringUtils.hasText(billNo)) {
            return 0;
        }
        return feeAccrualMapper.update(null, new LambdaUpdateWrapper<ProductFeeAccrualDO>()
                .eq(ProductFeeAccrualDO::getSettlementBillNo, billNo.trim())
                .eq(ProductFeeAccrualDO::getStatus, "SETTLED")
                .set(ProductFeeAccrualDO::getStatus, "PAYING")
                .set(ProductFeeAccrualDO::getSettledTime, null)
                .set(ProductFeeAccrualDO::getUpdater, operator));
    }

    @Transactional(rollbackFor = Exception.class)
    public ProductNavCorrectionDO executeNavCorrectionAtomically(ProductDO product, ProductNavDO beforeNav,
                                                                 LocalDate navDate, BigDecimal newNav,
                                                                 BigDecimal resolvedAccNav, String reason,
                                                                 String correctionNo, Long approvalRequestId,
                                                                 String makerUsername, String checkerUsername) {
        int oldVersion = beforeNav.getVersion() == null ? 1 : beforeNav.getVersion();
        BigDecimal oldNav = beforeNav.getNav();
        BigDecimal oldAccNav = beforeNav.getNavAcc();

        ProductNavDO updatedNav = productService.applyApprovedNavCorrection(
                product.getId(), navDate, newNav, resolvedAccNav, reason, checkerUsername);

        List<TaConfirmDO> affected = findActiveConfirmsByOfficialNav(product.getId(), beforeNav.getId(), navDate);
        BigDecimal totalShareDelta = BigDecimal.ZERO;
        long totalPayoutDeltaFen = 0L;
        int recalculatedCount = 0;
        List<Map<String, Object>> details = new ArrayList<>();

        for (TaConfirmDO c : affected) {
            int biz = c.getBizType() == null ? 0 : c.getBizType();
            if (biz != BIZ_TYPE_PURCHASE && biz != BIZ_TYPE_REDEEM && biz != BIZ_TYPE_REINVEST
                    && biz != BIZ_TYPE_SWITCH_IN && biz != BIZ_TYPE_SWITCH_OUT) {
                continue;
            }
            TradeOrderDO linkedOrder = (biz == BIZ_TYPE_PURCHASE || biz == BIZ_TYPE_REDEEM || biz == BIZ_TYPE_REINVEST)
                    && c.getOrderId() != null ? tradeOrderService.getValidOrder(c.getOrderId()) : null;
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
            } else if (biz == BIZ_TYPE_SWITCH_IN) {
                newShares = MoneyUtil.toYuan(Math.max(0L, oldConfirmAmt)).divide(newNav, SHARES_SCALE, RoundingMode.HALF_UP);
                holdingShareDelta = newShares.subtract(oldShares);
                if (holdingShareDelta.compareTo(BigDecimal.ZERO) != 0) {
                    applyHoldingShareCorrection(c.getCustomerId(), product.getId(), product.getProductCode(),
                            c.getConfirmNo(), navDate, correctionNo, newNav, holdingShareDelta);
                }
                if (c.getOrderId() != null) {
                    fundSwitchService.updateConfirmForNavCorrection(
                            c.getOrderId(), null, newNav, null, null, null, null, newShares,
                            truncate("净值更正(" + correctionNo + ")", 155), checkerUsername);
                }
            } else if (biz == BIZ_TYPE_SWITCH_OUT) {
                TaConfirmDO inConfirm = c.getOrderId() != null ? findActiveSwitchInConfirm(c.getOrderId()) : null;
                SwitchOutRecalc recalc = recalcSwitchOutByNewFromNav(c, product, inConfirm, newNav);
                newConfirmAmt = recalc.newOutAmount();
                newFee = recalc.newOutFee();
                newShares = oldShares;
                if (inConfirm != null) {
                    holdingShareDelta = recalc.toHoldingShareDelta();
                    if (holdingShareDelta.compareTo(BigDecimal.ZERO) != 0 || recalc.inNetDeltaFen() != 0L) {
                        applyHoldingShareCorrection(c.getCustomerId(), inConfirm.getProductId(),
                                inConfirm.getProductCode(), inConfirm.getConfirmNo(), navDate,
                                correctionNo, recalc.toNav(), holdingShareDelta, recalc.inNetDeltaFen());
                    }
                    confirmMapper.update(null, new LambdaUpdateWrapper<TaConfirmDO>()
                            .eq(TaConfirmDO::getId, inConfirm.getId())
                            .set(TaConfirmDO::getConfirmShares, recalc.newInShares())
                            .set(TaConfirmDO::getConfirmAmount, recalc.newInNetAmount())
                            .set(TaConfirmDO::getFee, recalc.newInFee())
                            .set(TaConfirmDO::getAppliedFeeRate, recalc.diffRate())
                            .set(TaConfirmDO::getFeeRemark,
                                    truncate("转出产品净值更正[" + correctionNo + "]：" + reason, 120))
                            .set(TaConfirmDO::getUpdater, checkerUsername));
                    if (c.getOrderId() != null) {
                        fundSwitchService.updateConfirmForNavCorrection(
                                c.getOrderId(), newNav, null,
                                recalc.newOutAmount(), recalc.newOutFee(),
                                recalc.newInFee(), recalc.newInNetAmount(), recalc.newInShares(),
                                truncate("净值更正(" + correctionNo + ")", 155), checkerUsername);
                    }
                } else if (c.getOrderId() != null) {
                    fundSwitchService.updateConfirmForNavCorrection(
                            c.getOrderId(), newNav, null, recalc.newOutAmount(), recalc.newOutFee(),
                            null, null, null, truncate("净值更正(" + correctionNo + ")", 155), checkerUsername);
                }
            } else {
                boolean byShares = linkedOrder != null && linkedOrder.getRedeemMode() != null && linkedOrder.getRedeemMode() > 0;
                if (!byShares) {
                    long grossFen = Math.max(0L, oldConfirmAmt + oldFee);
                    newShares = MoneyUtil.toYuan(grossFen).divide(newNav, SHARES_SCALE, RoundingMode.HALF_UP);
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

    private ConfirmResult confirmOrderInternal(Long orderId, String operator, LocalDate bizDate) {
        TradeOrderDO order = tradeOrderService.getValidOrder(orderId);
        boolean purchase = order.getBizType() == BIZ_TYPE_PURCHASE;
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
        confirm.setConfirmDate(bizDate);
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
            tradeOrderService.updateConfirmInfo(orderId, shares, nav, breakdown.fee(), rateMatch.rate(), rateMatch.remark());
        } else {
            HoldingDO locked = holdingService.lockOrCreateHolding(order.getCustomerId(), order.getProductId());
            boolean byShares = order.getRedeemMode() != null && order.getRedeemMode() > 0
                    && order.getShares() != null && order.getShares().compareTo(BigDecimal.ZERO) > 0;
            BigDecimal redeemShares = byShares
                    ? order.getShares()
                    : MoneyUtil.toYuan(order.getAmount()).divide(nav, SHARES_SCALE, RoundingMode.HALF_UP);
            long grossAmountFen = byShares
                    ? MoneyUtil.toFen(redeemShares.multiply(nav))
                    : order.getAmount();
            BigDecimal unfreezeShares = order.getFrozenShares() != null ? order.getFrozenShares() : BigDecimal.ZERO;
            BigDecimal holdingFrozen = locked.getFrozenShares() != null ? locked.getFrozenShares() : BigDecimal.ZERO;
            BigDecimal otherFrozen = holdingFrozen.subtract(unfreezeShares).max(BigDecimal.ZERO);
            BigDecimal maxRedeemable = locked.getShares().subtract(otherFrozen);
            if (maxRedeemable.compareTo(redeemShares) < 0) {
                throw ErrorCodeConstants.HOLDING_INSUFFICIENT.exception(
                        "持仓可用余额不足以按新净值确认（其余在途冻结 " + otherFrozen + " 份，本次需 " + redeemShares + " 份）");
            }
            TradeHoldingPort.RedeemFeeEstimate feeEst = holdingService.calcOrConsumeRedeemLots(
                    product, order.getCustomerId(), grossAmountFen, redeemShares,
                    confirm.getConfirmDate(), true);
            BigDecimal carriedYield = settleUnpaidYieldOnFullRedeem(locked, product, redeemShares, bizDate);
            BigDecimal totalRedeemShares = redeemShares.add(carriedYield);
            // 须在未付收益结转(applyDelta 加入 unpaidFen 到 costAmount)之后再扣减成本，确保全额清仓后 costAmount 归零
            long costDeduct = calcProportionalCostDeduct(locked, totalRedeemShares);
            long unpaidFen = MoneyUtil.toFen(carriedYield);
            long totalPayoutFen = feeEst.payoutFen() + unpaidFen;
            long totalGrossFen = grossAmountFen + unpaidFen;

            tradeOrderService.advanceStatus(orderId, OrderActionEnum.SHARE_CONFIRM, operator, "TA 份额确认");
            String confirmNo = nextConfirmNo();
            confirm.setConfirmNo(confirmNo);
            confirm.setConfirmShares(totalRedeemShares);
            confirm.setConfirmAmount(totalPayoutFen);
            confirm.setFee(feeEst.feeFen());
            confirm.setAppliedFeeRate(feeEst.effectiveRate());
            confirm.setFeeRemark(carriedYield.compareTo(BigDecimal.ZERO) > 0
                    ? truncate(feeEst.feeRemark() + "；含全额赎回结转未付收益" + carriedYield + "份", 120)
                    : feeEst.feeRemark());

            BigDecimal afterShares = locked.getShares().subtract(totalRedeemShares);
            applyLedger(order.getCustomerId(), order.getProductId(), order.getProductCode(),
                    LEDGER_REDEEM, totalRedeemShares.negate(), nav, totalGrossFen,
                    confirmNo, afterShares, bizDate);
            holdingService.applyDeltaAndUnfreeze(locked, totalRedeemShares.negate(), -costDeduct, unfreezeShares);
            tradeOrderService.updateConfirmInfo(orderId, totalRedeemShares, nav, feeEst.feeFen(),
                    feeEst.effectiveRate(), confirm.getFeeRemark());
            tradeOrderService.updateOrderAmount(orderId, totalPayoutFen);
            settlementService.createRedeemBill(orderId, null);
        }
        confirmMapper.insert(confirm);
        return new ConfirmResult(confirm, order);
    }

    private RegisterResult registerPurchaseInternal(Long orderId, String operator, LocalDate bizDate) {
        TradeOrderDO order = tradeOrderService.getValidOrder(orderId);
        TaConfirmDO confirm = confirmMapper.selectByOrderId(orderId);
        if (confirm == null) {
            throw ErrorCodeConstants.ORDER_NOT_CONFIRMABLE.exception();
        }
        HoldingDO locked = holdingService.lockOrCreateHolding(order.getCustomerId(), order.getProductId());
        tradeOrderService.advanceStatus(orderId, OrderActionEnum.REGISTER, operator, "TA 份额登记");
        BigDecimal afterShares = locked.getShares().add(confirm.getConfirmShares());
        applyLedger(order.getCustomerId(), order.getProductId(), order.getProductCode(),
                LEDGER_PURCHASE, confirm.getConfirmShares(), confirm.getNav(),
                confirm.getConfirmAmount(), confirm.getConfirmNo(), afterShares, bizDate);
        holdingService.applyDelta(locked, confirm.getConfirmShares(), confirm.getConfirmAmount());
        holdingService.addLot(order.getCustomerId(), order.getProductId(),
                confirm.getConfirmNo(), confirm.getConfirmDate(), confirm.getConfirmShares());
        return new RegisterResult(confirm, order);
    }

    private ProductNavDO requireOfficialNav(Long productId, LocalDate navDate) {
        ProductNavDO point = productService.findOfficialNav(productId, navDate);
        if (point == null) {
            throw ErrorCodeConstants.PRODUCT_NAV_MISSING.exception("缺少申请日 " + navDate + " 的正式净值");
        }
        return point;
    }

    public record SwitchOutRecalc(
            long newOutAmount,
            long newOutFee,
            BigDecimal diffRate,
            long newInFee,
            long newInNetAmount,
            BigDecimal toNav,
            BigDecimal oldInShares,
            BigDecimal newInShares,
            BigDecimal toHoldingShareDelta,
            long inNetDeltaFen) {
    }

    public TaConfirmDO findActiveSwitchInConfirm(Long switchId) {
        if (switchId == null) {
            return null;
        }
        return confirmMapper.selectOne(new LambdaQueryWrapper<TaConfirmDO>()
                .eq(TaConfirmDO::getOrderId, switchId)
                .eq(TaConfirmDO::getBizType, BIZ_TYPE_SWITCH_IN)
                .eq(TaConfirmDO::getStatus, 0)
                .last("LIMIT 1"));
    }

    public SwitchOutRecalc recalcSwitchOutByNewFromNav(TaConfirmDO outConfirm, ProductDO fromProduct,
                                                       TaConfirmDO inConfirm, BigDecimal newFromNav) {
        BigDecimal outShares = nonNullDec(outConfirm.getConfirmShares());
        long newOutAmount = MoneyUtil.toFen(outShares.multiply(newFromNav));
        BigDecimal outRate = outConfirm.getAppliedFeeRate() != null ? outConfirm.getAppliedFeeRate() : BigDecimal.ZERO;
        FeeCalculator.RedeemBreakdown outRb = feeCalculator.calcRedeem(newOutAmount, outRate);
        long newOutFee = outRb.fee();
        long afterOutFen = outRb.payout();

        if (inConfirm == null || inConfirm.getNav() == null || inConfirm.getNav().compareTo(BigDecimal.ZERO) <= 0) {
            return new SwitchOutRecalc(newOutAmount, newOutFee, BigDecimal.ZERO,
                    0L, 0L, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0L);
        }
        BigDecimal diffRate = inConfirm.getAppliedFeeRate() != null ? inConfirm.getAppliedFeeRate() : BigDecimal.ZERO;
        if (inConfirm.getProductId() != null && fromProduct != null) {
            ProductDO toProduct = productService.getValidProduct(inConfirm.getProductId());
            if (toProduct != null) {
                FeeRateMatch toRateMatch = productService.resolvePurchaseFeeRate(toProduct, afterOutFen);
                FeeRateMatch fromRateMatch = productService.resolvePurchaseFeeRate(fromProduct, newOutAmount);
                if (toRateMatch != null && fromRateMatch != null && toRateMatch.rate() != null && fromRateMatch.rate() != null) {
                    diffRate = toRateMatch.rate().compareTo(fromRateMatch.rate()) > 0
                            ? toRateMatch.rate().subtract(fromRateMatch.rate()) : BigDecimal.ZERO;
                }
            }
        }
        FeeCalculator.PurchaseBreakdown inBd = feeCalculator.calcPurchase(afterOutFen, diffRate);
        BigDecimal toNav = inConfirm.getNav();
        BigDecimal oldInShares = nonNullDec(inConfirm.getConfirmShares());
        BigDecimal newInShares = MoneyUtil.toYuan(inBd.netAmount()).divide(toNav, SHARES_SCALE, RoundingMode.HALF_UP);
        BigDecimal toDelta = newInShares.subtract(oldInShares);
        long inNetDelta = inBd.netAmount() - nonNullLong(inConfirm.getConfirmAmount());
        return new SwitchOutRecalc(newOutAmount, newOutFee, diffRate,
                inBd.fee(), inBd.netAmount(), toNav, oldInShares, newInShares, toDelta, inNetDelta);
    }

    private void applyHoldingShareCorrection(Long customerId, Long productId, String productCode,
                                             String origConfirmNo, LocalDate navDate,
                                             String correctionNo, BigDecimal newNav, BigDecimal holdingShareDelta) {
        applyHoldingShareCorrection(customerId, productId, productCode, origConfirmNo, navDate,
                correctionNo, newNav, holdingShareDelta, 0L);
    }

    private void applyHoldingShareCorrection(Long customerId, Long productId, String productCode,
                                             String origConfirmNo, LocalDate navDate,
                                             String correctionNo, BigDecimal newNav,
                                             BigDecimal holdingShareDelta, long costDelta) {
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
        if (holdingShareDelta.compareTo(BigDecimal.ZERO) != 0) {
            applyLedger(customerId, productId, productCode, LEDGER_REVERSE,
                    holdingShareDelta, newNav, 0L, correctionNo, afterShares, navDate);
        }
        holdingService.applyDelta(locked, holdingShareDelta, costDelta);
        if (holdingShareDelta.compareTo(BigDecimal.ZERO) > 0) {
            holdingService.addLot(customerId, productId, correctionNo, navDate, holdingShareDelta);
        } else if (holdingShareDelta.compareTo(BigDecimal.ZERO) < 0) {
            holdingService.deductLotForReversal(customerId, productId, origConfirmNo, holdingShareDelta.abs());
        }
    }

    public List<TaConfirmDO> findActiveConfirmsByOfficialNav(Long productId, Long officialNavId, LocalDate navDate) {
        return confirmMapper.selectList(new LambdaQueryWrapper<TaConfirmDO>()
                .eq(TaConfirmDO::getProductId, productId)
                .eq(TaConfirmDO::getStatus, 0)
                .and(w -> w.eq(TaConfirmDO::getProductNavId, officialNavId)
                        .or(sub -> sub.isNull(TaConfirmDO::getProductNavId).eq(TaConfirmDO::getApplyDate, navDate)))
                .orderByAsc(TaConfirmDO::getId));
    }

    @Transactional(rollbackFor = Exception.class)
    public long liquidateSingleHoldingAtomically(Long customerId, String customerName, ProductDO product,
                                               LocalDate targetDate, BigDecimal liqNav,
                                               String confirmNo, String billRemark, String operator) {
        HoldingDO locked = holdingService.lockOrCreateHolding(customerId, product.getId());
        BigDecimal shares = nonNullDec(locked.getShares());
        if (shares.compareTo(BigDecimal.ZERO) <= 0) {
            return 0L;
        }
        long payoutFen = MoneyUtil.toFen(shares.multiply(liqNav));
        holdingService.clearHoldingForLiquidation(locked, operator);

        TaConfirmDO confirm = new TaConfirmDO();
        confirm.setConfirmNo(confirmNo);
        confirm.setOrderId(null);
        confirm.setOrderNo(null);
        confirm.setBizType(BIZ_TYPE_LIQUIDATE);
        confirm.setCustomerId(customerId);
        confirm.setCustomerName(customerName);
        confirm.setProductId(product.getId());
        confirm.setProductCode(product.getProductCode());
        confirm.setProductName(product.getName());
        confirm.setApplyDate(targetDate);
        confirm.setConfirmDate(targetDate);
        confirm.setNav(liqNav);
        confirm.setConfirmShares(shares.negate());
        confirm.setConfirmAmount(payoutFen);
        confirm.setFee(0L);
        confirm.setAppliedFeeRate(BigDecimal.ZERO);
        confirm.setFeeRemark(truncate("产品清盘全额资产返还", 120));
        confirm.setStatus(0);
        confirmMapper.insert(confirm);

        applyLedger(customerId, product.getId(), product.getProductCode(),
                LEDGER_LIQUIDATE, shares.negate(), liqNav, payoutFen, confirmNo, BigDecimal.ZERO, targetDate);

        if (payoutFen > 0L) {
            settlementService.createLiquidationPayoutBill(
                    customerId, customerName, product.getId(), product.getOrgCode(),
                    confirmNo, payoutFen, billRemark, operator);
        }
        return payoutFen;
    }

    private void applyLedger(Long customerId, Long productId, String productCode, int ledgerBizType,
                             BigDecimal changeShares, BigDecimal nav, Long amount,
                             String confirmNo, BigDecimal afterShares, LocalDate bizDate) {
        ShareLedgerEntryDO entry = new ShareLedgerEntryDO();
        entry.setCustomerId(customerId);
        entry.setProductId(productId);
        entry.setProductCode(productCode);
        entry.setBizType(ledgerBizType);
        entry.setConfirmNo(confirmNo);
        entry.setBizDate(bizDate);
        entry.setChangeShares(changeShares);
        entry.setNav(nav);
        entry.setAmount(amount);
        entry.setAfterShares(afterShares);
        ledgerMapper.insert(entry);
    }

    private BigDecimal settleUnpaidYieldOnFullRedeem(HoldingDO locked, ProductDO product,
                                                     BigDecimal redeemShares, LocalDate bizDate) {
        if (!Integer.valueOf(ProductDO.TYPE_MONEY).equals(product.getType())) {
            return BigDecimal.ZERO;
        }
        if (locked.getShares().subtract(redeemShares).compareTo(BigDecimal.ZERO) != 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal unpaid = locked.getUnpaidYield();
        if (unpaid == null || unpaid.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO;
        }
        long unpaidFen = MoneyUtil.toFen(unpaid);
        String yieldConfirmNo = nextConfirmNo();
        BigDecimal afterYield = locked.getShares().add(unpaid);
        applyLedger(locked.getCustomerId(), product.getId(), product.getProductCode(),
                LEDGER_MF_YIELD, unpaid, BigDecimal.ONE, unpaidFen, yieldConfirmNo, afterYield, bizDate);
        holdingService.applyDelta(locked, unpaid, unpaidFen);
        holdingService.clearUnpaidYield(locked);

        moneyFundAccrualMapper.update(null, new LambdaUpdateWrapper<MoneyFundAccrualDO>()
                .eq(MoneyFundAccrualDO::getProductId, product.getId())
                .eq(MoneyFundAccrualDO::getCustomerId, locked.getCustomerId())
                .eq(MoneyFundAccrualDO::getAccrualMode, "UNPAID_ACCRUE")
                .eq(MoneyFundAccrualDO::getSettledFlag, 0)
                .set(MoneyFundAccrualDO::getSettledFlag, 1)
                .set(MoneyFundAccrualDO::getLedgerNo, yieldConfirmNo));

        MoneyFundAccrualDO rec = new MoneyFundAccrualDO();
        rec.setProductId(product.getId());
        rec.setCustomerId(locked.getCustomerId());
        rec.setAccrualDate(bizDate);
        rec.setHoldingShares(redeemShares);
        rec.setProfit10k(product.getProfit10k() != null ? product.getProfit10k() : BigDecimal.ZERO);
        rec.setSharesGain(unpaid);
        rec.setAccrualMode("REDEEM_CARRY");
        rec.setSettledFlag(1);
        rec.setLedgerNo(yieldConfirmNo);
        moneyFundAccrualMapper.insert(rec);
        return unpaid;
    }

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

    private String nextConfirmNo() {
        String key = serialService.dateKey("TA");
        return key + serialService.nextFormatted(key, 8);
    }

    private static BigDecimal nonNullDec(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static long nonNullLong(Long v) {
        return v == null ? 0L : v;
    }

    private static String truncate(String str, int maxLen) {
        if (str == null || str.length() <= maxLen) {
            return str;
        }
        return str.substring(0, maxLen);
    }
}
