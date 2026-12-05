package com.sam.invest.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.lock.DistributedLockService;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.service.CustomerService;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.service.FeeRateMatch;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.trade.controller.vo.SwitchCreateReqVO;
import com.sam.invest.trade.controller.vo.SwitchPreviewRespVO;
import com.sam.invest.trade.dal.dataobject.FundSwitchOrderDO;
import com.sam.invest.trade.dal.mysql.FundSwitchOrderMapper;
import com.sam.invest.trade.dal.mysql.TradeOrderMapper;
import com.sam.invest.trade.enums.ErrorCodeConstants;
import com.sam.invest.trade.service.port.TradeHoldingPort;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * 基金转换服务实现（同客户跨产品份额转换：预检试算、冻结下单、撤单解冻、TA 确认回写）。
 */
@Slf4j
@Service
public class FundSwitchServiceImpl implements FundSwitchService {

    private static final String STATUS_SUBMIT = "SUBMIT";
    private static final String STATUS_CONFIRMED = "CONFIRMED";
    private static final String STATUS_CANCELLED = "CANCELLED";
    private static final int SHARES_SCALE = 2;

    private final FundSwitchOrderMapper switchOrderMapper;
    private final TradeOrderMapper orderMapper;
    private final CustomerService customerService;
    private final ProductService productService;
    private final TradeHoldingPort holdingPort;
    private final TradeRiskRuleHelper riskRuleHelper;
    private final FeeCalculator feeCalculator;
    private final TradeCalendarService tradeCalendarService;
    private final SerialService serialService;
    private final DistributedLockService lockService;
    private final TransactionTemplate txTemplate;

    public FundSwitchServiceImpl(FundSwitchOrderMapper switchOrderMapper,
                                 TradeOrderMapper orderMapper,
                                 CustomerService customerService,
                                 ProductService productService,
                                 TradeHoldingPort holdingPort,
                                 TradeRiskRuleHelper riskRuleHelper,
                                 FeeCalculator feeCalculator,
                                 TradeCalendarService tradeCalendarService,
                                 SerialService serialService,
                                 DistributedLockService lockService,
                                 PlatformTransactionManager transactionManager) {
        this.switchOrderMapper = switchOrderMapper;
        this.orderMapper = orderMapper;
        this.customerService = customerService;
        this.productService = productService;
        this.holdingPort = holdingPort;
        this.riskRuleHelper = riskRuleHelper;
        this.feeCalculator = feeCalculator;
        this.tradeCalendarService = tradeCalendarService;
        this.serialService = serialService;
        this.lockService = lockService;
        this.txTemplate = new TransactionTemplate(transactionManager);
    }

    @Override
    public SwitchPreviewRespVO previewSwitch(SwitchCreateReqVO reqVO) {
        CustomerDO customer = customerService.getValidCustomer(reqVO.getCustomerId());
        ProductDO fromProduct = productService.getValidProduct(reqVO.getFromProductId());
        ProductDO toProduct = productService.getValidProduct(reqVO.getToProductId());
        java.time.LocalDateTime submitMoment = reqVO.getOrderTime() != null ? reqVO.getOrderTime() : java.time.LocalDateTime.now();
        LocalDate applyDate = tradeCalendarService.resolveApplyDate(submitMoment.toLocalDate(), submitMoment);
        SwitchPreviewRespVO pv = evaluateSwitch(reqVO, customer, fromProduct, toProduct, applyDate, false).preview();
        boolean dayOpen = tradeCalendarService.isTradingDay(submitMoment.toLocalDate());
        boolean afterCut = dayOpen && !applyDate.equals(submitMoment.toLocalDate());
        pv.setApplyDate(applyDate);
        pv.setConfirmDate(tradeCalendarService.addTradingDays(applyDate, 1));
        pv.setAfterCutOff(afterCut);
        pv.setCutOffNotice(!dayOpen
                ? "今日休市，转换受理顺延至 " + applyDate
                : (afterCut ? "已过当日 " + tradeCalendarService.getCutOffTimeText() + " 收市截点，顺延至 " + applyDate
                        : "今日交易时段内受理，归属 " + applyDate));
        return pv;
    }

    @Override
    public FundSwitchOrderDO createSwitch(SwitchCreateReqVO reqVO) {
        if (StringUtils.hasText(reqVO.getClientReqId())) {
            FundSwitchOrderDO existed = switchOrderMapper.selectByClientReqId(reqVO.getClientReqId());
            if (existed != null) {
                return existed;
            }
        }
        ProductDO toProductMeta = productService.getValidProduct(reqVO.getToProductId());
        boolean needLimitLock = toProductMeta.getDailyPurchaseLimit() != null
                || toProductMeta.getMaxHoldingAmount() != null;
        if (needLimitLock) {
            String lockKey = "sam:lock:trade:limit:" + reqVO.getCustomerId() + ":" + reqVO.getToProductId();
            return lockService.executeWithLock(lockKey, 10_000L, 30_000L,
                    "同客户目标产品限额核算中，请稍后重试",
                    () -> txTemplate.execute(st -> createSwitchInTx(reqVO)));
        }
        return txTemplate.execute(st -> createSwitchInTx(reqVO));
    }

    private FundSwitchOrderDO createSwitchInTx(SwitchCreateReqVO reqVO) {
        if (StringUtils.hasText(reqVO.getClientReqId())) {
            FundSwitchOrderDO existed = switchOrderMapper.selectByClientReqId(reqVO.getClientReqId());
            if (existed != null) {
                return existed;
            }
        }
        CustomerDO customer = customerService.getValidCustomer(reqVO.getCustomerId());
        ProductDO fromProduct = productService.getValidProduct(reqVO.getFromProductId());
        ProductDO toProduct = productService.getValidProduct(reqVO.getToProductId());
        java.time.LocalDateTime submitMoment = reqVO.getOrderTime() != null ? reqVO.getOrderTime() : java.time.LocalDateTime.now();
        LocalDate applyDate = tradeCalendarService.resolveApplyDate(submitMoment.toLocalDate(), submitMoment);

        EvaluationResult eval = evaluateSwitch(reqVO, customer, fromProduct, toProduct, applyDate, true);
        if (eval.blockingException() != null) {
            throw eval.blockingException();
        }

        int switchMode = reqVO.getSwitchMode() == null ? 0 : reqVO.getSwitchMode();
        BigDecimal frozenShares;
        if (switchMode == 1) {
            frozenShares = holdingPort.freezeFullAvailableForRedeem(customer.getId(), fromProduct.getId());
            if (frozenShares.compareTo(BigDecimal.ZERO) <= 0) {
                throw ErrorCodeConstants.HOLDING_AVAILABLE_INSUFFICIENT.exception("当前可用持仓份额为 0，无法全额转出");
            }
        } else {
            frozenShares = reqVO.getSwitchShares().setScale(SHARES_SCALE, RoundingMode.HALF_UP);
            holdingPort.freezeForRedeem(customer.getId(), fromProduct.getId(), frozenShares,
                    fromProduct.getMinRedeemShares(), fromProduct.getMinHoldingShares());
        }

        LocalDate confirmDate = tradeCalendarService.addTradingDays(applyDate, 1);
        FundSwitchOrderDO order = new FundSwitchOrderDO();
        order.setSwitchNo(nextSwitchNo());
        order.setCustomerId(customer.getId());
        order.setCustomerName(customer.getName());
        order.setFromProductId(fromProduct.getId());
        order.setFromProductCode(fromProduct.getProductCode());
        order.setFromProductName(fromProduct.getName());
        order.setToProductId(toProduct.getId());
        order.setToProductCode(toProduct.getProductCode());
        order.setToProductName(toProduct.getName());
        order.setSwitchMode(switchMode);
        order.setSwitchShares(frozenShares);
        order.setFrozenShares(frozenShares);
        order.setApplyDate(applyDate);
        order.setConfirmDate(confirmDate);
        order.setOutAmount(eval.preview().getEstimatedOutAmount());
        order.setOutFee(eval.preview().getEstimatedOutFee());
        order.setInFee(eval.preview().getEstimatedInFee());
        order.setInNetAmount(eval.preview().getEstimatedInNetAmount());
        order.setInShares(eval.preview().getEstimatedInShares());
        order.setFeeRemark(eval.preview().getFeeRemark());
        order.setStatus(STATUS_SUBMIT);
        order.setRemark(reqVO.getRemark());
        order.setClientReqId(StringUtils.hasText(reqVO.getClientReqId()) ? reqVO.getClientReqId() : null);
        try {
            switchOrderMapper.insert(order);
        } catch (DuplicateKeyException ex) {
            if (StringUtils.hasText(reqVO.getClientReqId())) {
                FundSwitchOrderDO dup = switchOrderMapper.selectByClientReqId(reqVO.getClientReqId());
                if (dup != null) {
                    throw ex; // 触发回滚并避免重复冻结；前端重试会直接命中幂等查库
                }
            }
            throw ex;
        }
        return order;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelSwitch(Long id, String reason) {
        FundSwitchOrderDO order = getValidSwitch(id);
        if (!STATUS_SUBMIT.equals(order.getStatus())) {
            throw ErrorCodeConstants.SWITCH_STATUS_INVALID.exception();
        }
        int rows = switchOrderMapper.update(null, new LambdaUpdateWrapper<FundSwitchOrderDO>()
                .eq(FundSwitchOrderDO::getId, id)
                .eq(FundSwitchOrderDO::getStatus, STATUS_SUBMIT)
                .set(FundSwitchOrderDO::getStatus, STATUS_CANCELLED)
                .set(FundSwitchOrderDO::getFrozenShares, BigDecimal.ZERO)
                .set(FundSwitchOrderDO::getCancelReason, StringUtils.hasText(reason) ? reason : "人工撤单"));
        if (rows == 0) {
            throw ErrorCodeConstants.SWITCH_STATUS_INVALID.exception();
        }
        BigDecimal frozen = order.getFrozenShares();
        if (frozen != null && frozen.compareTo(BigDecimal.ZERO) > 0) {
            holdingPort.unfreezeForRedeem(order.getCustomerId(), order.getFromProductId(), frozen);
        }
    }

    @Override
    public PageResult<FundSwitchOrderDO> getSwitchPage(Long customerId, String status, String keyword,
                                                       int pageNo, int pageSize) {
        LambdaQueryWrapper<FundSwitchOrderDO> qw = new LambdaQueryWrapper<FundSwitchOrderDO>()
                .eq(customerId != null, FundSwitchOrderDO::getCustomerId, customerId)
                .eq(StringUtils.hasText(status), FundSwitchOrderDO::getStatus, status)
                .orderByDesc(FundSwitchOrderDO::getId);
        if (StringUtils.hasText(keyword)) {
            qw.and(w -> w.like(FundSwitchOrderDO::getSwitchNo, keyword)
                    .or().like(FundSwitchOrderDO::getCustomerName, keyword)
                    .or().like(FundSwitchOrderDO::getFromProductName, keyword)
                    .or().like(FundSwitchOrderDO::getToProductName, keyword));
        }
        Page<FundSwitchOrderDO> page = switchOrderMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    public FundSwitchOrderDO getValidSwitch(Long id) {
        FundSwitchOrderDO order = switchOrderMapper.selectById(id);
        if (order == null) {
            throw ErrorCodeConstants.SWITCH_NOT_EXISTS.exception();
        }
        return order;
    }

    @Override
    public List<FundSwitchOrderDO> findPendingSwitchesAfterId(Long afterId, int limit) {
        return switchOrderMapper.selectByStatusAfterId(STATUS_SUBMIT, afterId, limit);
    }

    @Override
    public void markConfirmed(Long switchId, LocalDate confirmDate, BigDecimal fromNav, BigDecimal toNav,
                              Long outAmount, Long outFee, Long inFee, Long inNetAmount,
                              BigDecimal inShares, String feeRemark, String operator) {
        int rows = switchOrderMapper.update(null, new LambdaUpdateWrapper<FundSwitchOrderDO>()
                .eq(FundSwitchOrderDO::getId, switchId)
                .eq(FundSwitchOrderDO::getStatus, STATUS_SUBMIT)
                .set(FundSwitchOrderDO::getStatus, STATUS_CONFIRMED)
                .set(FundSwitchOrderDO::getFrozenShares, BigDecimal.ZERO)
                .set(FundSwitchOrderDO::getConfirmDate, confirmDate)
                .set(FundSwitchOrderDO::getFromNav, fromNav)
                .set(FundSwitchOrderDO::getToNav, toNav)
                .set(FundSwitchOrderDO::getOutAmount, outAmount)
                .set(FundSwitchOrderDO::getOutFee, outFee)
                .set(FundSwitchOrderDO::getInFee, inFee)
                .set(FundSwitchOrderDO::getInNetAmount, inNetAmount)
                .set(FundSwitchOrderDO::getInShares, inShares)
                .set(FundSwitchOrderDO::getFeeRemark, feeRemark)
                .set(FundSwitchOrderDO::getUpdater, operator));
        if (rows == 0) {
            throw ErrorCodeConstants.SWITCH_STATUS_INVALID.exception();
        }
    }

    private EvaluationResult evaluateSwitch(SwitchCreateReqVO reqVO, CustomerDO customer,
                                            ProductDO fromProduct, ProductDO toProduct,
                                            LocalDate applyDate, boolean enforceConfirmMismatch) {
        SwitchPreviewRespVO p = new SwitchPreviewRespVO();
        TradeHoldingPort.HoldingSnapshot fromSnap = holdingPort.getSnapshot(customer.getId(), fromProduct.getId());
        p.setFromTotalShares(fromSnap.totalShares());
        p.setFromFrozenShares(fromSnap.frozenShares());
        p.setFromAvailableShares(fromSnap.availableShares());

        int switchMode = reqVO.getSwitchMode() == null ? 0 : reqVO.getSwitchMode();
        BigDecimal switchShares = switchMode == 1
                ? fromSnap.availableShares()
                : (reqVO.getSwitchShares() != null
                        ? reqVO.getSwitchShares().setScale(SHARES_SCALE, RoundingMode.HALF_UP)
                        : BigDecimal.ZERO);
        p.setSwitchShares(switchShares);

        BigDecimal fromNav = fromProduct.getNav() != null && fromProduct.getNav().compareTo(BigDecimal.ZERO) > 0
                ? fromProduct.getNav() : BigDecimal.ONE;
        BigDecimal toNav = toProduct.getNav() != null && toProduct.getNav().compareTo(BigDecimal.ZERO) > 0
                ? toProduct.getNav() : BigDecimal.ONE;

        long outAmount = switchShares.compareTo(BigDecimal.ZERO) > 0
                ? MoneyUtil.toFen(switchShares.multiply(fromNav)) : 0L;
        TradeHoldingPort.RedeemFeeEstimate outFeeEst = holdingPort.estimateRedeemFee(
                fromProduct, customer.getId(), outAmount, switchShares, applyDate);
        long afterOutFen = Math.max(0L, outAmount - outFeeEst.feeFen());

        FeeRateMatch toRateMatch = productService.resolvePurchaseFeeRate(toProduct, afterOutFen);
        FeeRateMatch fromRateMatch = productService.resolvePurchaseFeeRate(fromProduct, outAmount);
        BigDecimal diffRate = toRateMatch.rate().compareTo(fromRateMatch.rate()) > 0
                ? toRateMatch.rate().subtract(fromRateMatch.rate()) : BigDecimal.ZERO;
        FeeCalculator.PurchaseBreakdown inBd = feeCalculator.calcPurchase(afterOutFen, diffRate);
        BigDecimal inShares = inBd.netAmount() > 0 && toProduct.getNav() != null && toProduct.getNav().compareTo(BigDecimal.ZERO) > 0
                ? MoneyUtil.toYuan(inBd.netAmount()).divide(toNav, SHARES_SCALE, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        String diffPct = diffRate.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP) + "%";
        String feeRemark = "转出[" + outFeeEst.feeRemark() + "]；转入补差[" + diffPct + "]";
        if (feeRemark.length() > 155) {
            feeRemark = feeRemark.substring(0, 155);
        }

        p.setEstimatedOutAmount(outAmount);
        p.setEstimatedOutFee(outFeeEst.feeFen());
        p.setEstimatedInFee(inBd.fee());
        p.setEstimatedInNetAmount(inBd.netAmount());
        p.setEstimatedInShares(inShares);
        p.setPunitiveFeeTriggered(outFeeEst.punitiveTriggered());
        p.setFeeRemark(feeRemark);

        ServiceException blockEx = null;
        if (customer.getStatus() != 0) {
            blockEx = new ServiceException(400, "客户已冻结，禁止基金转换");
        } else if (Objects.equals(fromProduct.getId(), toProduct.getId())) {
            blockEx = ErrorCodeConstants.SWITCH_SAME_PRODUCT.exception();
        } else if (fromProduct.getStatus() == 2) {
            blockEx = new ServiceException(400, "转出产品清算中，禁止转换");
        } else if (fromProduct.getStatus() == 3 || fromProduct.getStatus() == 4 || fromProduct.isInClosedPeriod(applyDate)) {
            blockEx = new ServiceException(400, "转出产品处于募集期或封闭期，禁止基金转换");
        } else if (toProduct.getStatus() == 4 || toProduct.isInClosedPeriod(applyDate)) {
            blockEx = new ServiceException(400, "转入产品处于封闭期，禁止基金转换");
        } else if (toProduct.getStatus() != 0) {
            blockEx = new ServiceException(400, toProduct.getStatus() == 2 ? "转入产品清算中，禁止转换" : "转入产品已暂停申购/处于募集期，禁止转入");
        } else if (fromProduct.getNav() == null || fromProduct.getNav().compareTo(BigDecimal.ZERO) <= 0
                || toProduct.getNav() == null || toProduct.getNav().compareTo(BigDecimal.ZERO) <= 0) {
            blockEx = new ServiceException(400, "转出或转入产品净值无效，暂不可转换");
        }

        // 转入产品适当性校验
        TradeRiskRuleHelper.RiskCheckOutcome risk = riskRuleHelper.evaluateSuitability(
                customer, toProduct, Boolean.TRUE.equals(reqVO.getConfirmRiskMismatch()));
        p.setRiskCheckStatus(risk.status());
        p.setRiskCheckMessage(risk.message());
        if (blockEx == null && risk.exception() != null) {
            if (!"MISMATCH_CONFIRMABLE".equals(risk.status()) || enforceConfirmMismatch) {
                blockEx = risk.exception();
            }
        }

        // 转出份额 & 最低保留控制
        if (blockEx == null) {
            if (switchMode == 0 && (reqVO.getSwitchShares() == null || reqVO.getSwitchShares().compareTo(BigDecimal.ZERO) <= 0)) {
                blockEx = ErrorCodeConstants.ORDER_AMOUNT_INVALID.exception("请输入大于 0 的转出份额");
            } else if (switchShares.compareTo(BigDecimal.ZERO) <= 0) {
                blockEx = ErrorCodeConstants.HOLDING_AVAILABLE_INSUFFICIENT.exception("当前可用持仓份额为 0，无法转出");
            } else if (fromSnap.availableShares().compareTo(switchShares) < 0) {
                blockEx = ErrorCodeConstants.HOLDING_AVAILABLE_INSUFFICIENT.exception(
                        "可用持仓份额不足：当前可用 " + fromSnap.availableShares().setScale(2, RoundingMode.HALF_UP)
                                + " 份（在途冻结 " + fromSnap.frozenShares().setScale(2, RoundingMode.HALF_UP)
                                + " 份），本次转出 " + switchShares.setScale(2, RoundingMode.HALF_UP) + " 份");
            } else if (switchMode == 0) {
                BigDecimal remaining = fromSnap.availableShares().subtract(switchShares);
                BigDecimal minRedeem = fromProduct.getMinRedeemShares() == null ? BigDecimal.ZERO : fromProduct.getMinRedeemShares();
                BigDecimal minKeep = fromProduct.getMinHoldingShares() == null ? BigDecimal.ZERO : fromProduct.getMinHoldingShares();
                if (remaining.compareTo(BigDecimal.ZERO) > 0 && switchShares.compareTo(minRedeem) < 0) {
                    blockEx = ErrorCodeConstants.ORDER_BELOW_MIN_REDEEM.exception(
                            "部分转出份额不能低于最低赎回份额 " + minRedeem.setScale(2, RoundingMode.HALF_UP) + " 份");
                } else if (remaining.compareTo(BigDecimal.ZERO) > 0 && remaining.compareTo(minKeep) < 0) {
                    blockEx = ErrorCodeConstants.ORDER_BELOW_MIN_REMAINING.exception(
                            "转出后剩余可用份额 " + remaining.setScale(2, RoundingMode.HALF_UP)
                                    + " 份低于最低保留份额 " + minKeep.setScale(2, RoundingMode.HALF_UP) + " 份");
                }
            }
        }

        // 转入产品限额规则
        if (blockEx == null) {
            TradeHoldingPort.HoldingSnapshot toSnap = holdingPort.getSnapshot(customer.getId(), toProduct.getId());
            boolean additional = toSnap.hasEverHeld() || toSnap.totalShares().compareTo(BigDecimal.ZERO) > 0;
            long minPurchase = additional
                    ? (toProduct.getMinAddPurchaseAmount() != null ? toProduct.getMinAddPurchaseAmount() : 10000L)
                    : (toProduct.getMinPurchaseAmount() != null ? toProduct.getMinPurchaseAmount() : 10000L);
            if (outAmount < minPurchase) {
                blockEx = ErrorCodeConstants.ORDER_BELOW_MIN_PURCHASE.exception(
                        "转出折算金额 ¥" + MoneyUtil.toYuanPlain(outAmount)
                                + " 低于转入产品最低" + (additional ? "追加" : "首次") + "申购金额 ¥"
                                + MoneyUtil.toYuanPlain(minPurchase));
            } else if (toProduct.getMaxSinglePurchaseAmount() != null
                    && outAmount > toProduct.getMaxSinglePurchaseAmount()) {
                blockEx = ErrorCodeConstants.ORDER_EXCEED_SINGLE_LIMIT.exception(
                        "超过转入产品单笔申购上限 ¥" + MoneyUtil.toYuanPlain(toProduct.getMaxSinglePurchaseAmount()));
            } else if (toProduct.getDailyPurchaseLimit() != null) {
                long todaySum = nonNull(orderMapper.sumDailyPurchaseAmount(customer.getId(), toProduct.getId(), applyDate))
                        + nonNull(switchOrderMapper.sumDailySwitchInAmount(customer.getId(), toProduct.getId(), applyDate));
                if (todaySum + outAmount > toProduct.getDailyPurchaseLimit()) {
                    blockEx = ErrorCodeConstants.ORDER_EXCEED_DAILY_LIMIT.exception(
                            "当日累计转入/申购将达 ¥" + MoneyUtil.toYuanPlain(todaySum + outAmount)
                                    + "，超过单日上限 ¥" + MoneyUtil.toYuanPlain(toProduct.getDailyPurchaseLimit()));
                }
            }
            if (blockEx == null && toProduct.getMaxHoldingAmount() != null) {
                long currentHoldFen = MoneyUtil.toFen(toSnap.totalShares().multiply(toNav));
                long pendingPurchaseFen = nonNull(orderMapper.sumPendingPurchaseAmount(customer.getId(), toProduct.getId()))
                        + nonNull(switchOrderMapper.sumPendingSwitchInAmount(customer.getId(), toProduct.getId()));
                if (currentHoldFen + pendingPurchaseFen + outAmount > toProduct.getMaxHoldingAmount()) {
                    blockEx = ErrorCodeConstants.ORDER_EXCEED_HOLDING_LIMIT.exception(
                            "转入后持仓与在途总金额将达 ¥" + MoneyUtil.toYuanPlain(currentHoldFen + pendingPurchaseFen + outAmount)
                                    + "，超过转入产品最大持有上限 ¥" + MoneyUtil.toYuanPlain(toProduct.getMaxHoldingAmount()));
                }
            }
        }

        p.setPass(blockEx == null);
        p.setBlockReason(blockEx == null ? null : blockEx.getMessage());
        return new EvaluationResult(p, blockEx);
    }

    private String nextSwitchNo() {
        String key = serialService.dateKey("ZH");
        return key + serialService.nextFormatted(key, 8);
    }

    private static long nonNull(Long v) {
        return v == null ? 0L : v;
    }

    private record EvaluationResult(SwitchPreviewRespVO preview, ServiceException blockingException) {
    }
}
