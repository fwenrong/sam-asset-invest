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
import com.sam.invest.customer.dal.dataobject.CustomerFundAccountDO;
import com.sam.invest.customer.service.CustomerFundAccountService;
import com.sam.invest.customer.service.CustomerService;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.trade.controller.vo.AipPlanCreateReqVO;
import com.sam.invest.trade.controller.vo.OrderCreateReqVO;
import com.sam.invest.trade.controller.vo.OrderRespVO;
import com.sam.invest.trade.dal.dataobject.AipExecLogDO;
import com.sam.invest.trade.dal.dataobject.AipPlanDO;
import com.sam.invest.trade.dal.dataobject.RiskBlacklistDO;
import com.sam.invest.trade.dal.mysql.AipExecLogMapper;
import com.sam.invest.trade.dal.mysql.AipPlanMapper;
import com.sam.invest.trade.enums.ErrorCodeConstants;
import com.sam.invest.trade.service.manager.AipPlanManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.TemporalAdjusters;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 基金定投计划服务实现（支持每日交易日历调度、单期 REQUIRES_NEW 事务与失败隔离日志）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AipPlanServiceImpl implements AipPlanService {

    private static final String STATUS_ACTIVE = "ACTIVE";
    private static final String STATUS_PAUSED = "PAUSED";
    private static final String STATUS_TERMINATED = "TERMINATED";
    private static final Set<String> VALID_CYCLES = Set.of("DAILY", "WEEKLY", "MONTHLY");
    private static final int BATCH_SCAN_SIZE = 500;

    private final AipPlanMapper aipPlanMapper;
    private final AipExecLogMapper aipExecLogMapper;
    private final TradeOrderService tradeOrderService;
    private final CustomerService customerService;
    private final ProductService productService;
    private final CustomerFundAccountService fundAccountService;
    private final TradeRiskRuleHelper riskRuleHelper;
    private final TradeCalendarService tradeCalendarService;
    private final SerialService serialService;
    private final DistributedLockService lockService;
    private final DataScopeService dataScopeService;
    private final AipPlanManager aipPlanManager;

    @Autowired(required = false)
    private RiskControlService riskControlService;

    @Override
    public PageResult<AipPlanDO> getPlanPage(Long customerId, String status, String keyword, int pageNo, int pageSize) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        LambdaQueryWrapper<AipPlanDO> qw = new LambdaQueryWrapper<AipPlanDO>()
                .eq(customerId != null, AipPlanDO::getCustomerId, customerId)
                .eq(StringUtils.hasText(status), AipPlanDO::getStatus, status)
                .orderByDesc(AipPlanDO::getId);
        if (!scope.isAllOrg()) {
            String safeOrg = scope.getOrgCode().replace("'", "");
            String ownerCond = scope.isSelfOnly() && scope.getUserId() != null
                    ? " AND owner_user_id = " + scope.getUserId() : "";
            qw.inSql(AipPlanDO::getCustomerId,
                    "SELECT id FROM customer WHERE deleted = 0 AND org_code = '" + safeOrg + "'" + ownerCond);
        }
        if (scope.isProductTypeRestricted()) {
            String ptList = scope.getAllowedProductTypes().stream().map(String::valueOf).collect(Collectors.joining(","));
            qw.inSql(AipPlanDO::getProductId,
                    "SELECT id FROM product WHERE deleted = 0 AND type IN (" + ptList + ")");
        }
        if (StringUtils.hasText(keyword)) {
            qw.and(w -> w.like(AipPlanDO::getPlanNo, keyword)
                    .or().like(AipPlanDO::getCustomerName, keyword)
                    .or().like(AipPlanDO::getProductName, keyword)
                    .or().like(AipPlanDO::getProductCode, keyword));
        }
        Page<AipPlanDO> page = aipPlanMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    public AipPlanDO getValidPlan(Long id) {
        AipPlanDO plan = aipPlanMapper.selectById(id);
        if (plan == null) {
            throw ErrorCodeConstants.AIP_PLAN_NOT_EXISTS.exception();
        }
        customerService.getValidCustomer(plan.getCustomerId());
        return plan;
    }

    @Override
    public AipPlanDO createPlan(AipPlanCreateReqVO reqVO) {
        CustomerDO customer = customerService.getValidCustomer(reqVO.getCustomerId());
        if (customer.getStatus() != 0) {
            throw new ServiceException(400, "客户已冻结，禁止开通定投计划");
        }
        if (riskControlService != null) {
            RiskBlacklistDO bl = riskControlService.findActiveBlacklistHit(customer, null);
            if (bl != null) {
                throw ErrorCodeConstants.RISK_BLACKLIST_HIT.exception(
                        "命中风控黑名单[" + bl.getBlacklistNo() + "]：" + bl.getReason());
            }
        }
        ProductDO product = productService.getValidProduct(reqVO.getProductId());
        if (product.getStatus() != 0) {
            throw new ServiceException(400, product.isLiquidatingOrFinal() ? "该产品处于清算中或已终止，禁止定投" : "该产品已暂停申购，禁止定投");
        }
        TradeRiskRuleHelper.RiskCheckOutcome risk = riskRuleHelper.evaluateSuitability(
                customer, product, Boolean.TRUE.equals(reqVO.getConfirmRiskMismatch()));
        if (risk.exception() != null) {
            throw risk.exception();
        }
        long minAmt = product.getMinAddPurchaseAmount() != null ? product.getMinAddPurchaseAmount()
                : (product.getMinPurchaseAmount() != null ? product.getMinPurchaseAmount() : 10000L);
        if (reqVO.getAmount() < minAmt) {
            throw ErrorCodeConstants.ORDER_BELOW_MIN_PURCHASE.exception(
                    "每期定投金额不能低于产品最低申购金额 ¥" + MoneyUtil.toYuanPlain(minAmt));
        }
        if (product.getMaxSinglePurchaseAmount() != null && reqVO.getAmount() > product.getMaxSinglePurchaseAmount()) {
            throw ErrorCodeConstants.ORDER_EXCEED_SINGLE_LIMIT.exception(
                    "每期定投金额超过单笔申购上限 ¥" + MoneyUtil.toYuanPlain(product.getMaxSinglePurchaseAmount()));
        }
        if (product.getMaxHoldingAmount() != null && reqVO.getAmount() > product.getMaxHoldingAmount()) {
            throw ErrorCodeConstants.ORDER_EXCEED_HOLDING_LIMIT.exception(
                    "每期定投金额超过单客户最大持有上限 ¥" + MoneyUtil.toYuanPlain(product.getMaxHoldingAmount()));
        }
        CustomerFundAccountDO acc = fundAccountService.getPrimaryActiveAccount(customer.getId(), reqVO.getFundAccountId());
        if (acc == null) {
            throw com.sam.invest.customer.enums.ErrorCodeConstants.FUND_ACCOUNT_BALANCE_INSUFFICIENT.exception(
                    "客户暂无可用资金账户，请先开立并激活资金账户");
        }

        String cycleType = reqVO.getCycleType().trim().toUpperCase(Locale.ROOT);
        if (!VALID_CYCLES.contains(cycleType)) {
            throw new ServiceException(400, "定投周期仅支持 DAILY / WEEKLY / MONTHLY");
        }
        int cycleValue = normalizeCycleValue(cycleType, reqVO.getCycleValue());
        LocalDate nextExec = reqVO.getFirstExecDate() != null
                ? tradeCalendarService.nextOrSameTradingDay(reqVO.getFirstExecDate())
                : computeInitialExecDate(cycleType, cycleValue, LocalDate.now());

        AipPlanDO plan = new AipPlanDO();
        plan.setPlanNo(nextPlanNo());
        plan.setCustomerId(customer.getId());
        plan.setCustomerName(customer.getName());
        plan.setProductId(product.getId());
        plan.setProductCode(product.getProductCode());
        plan.setProductName(product.getName());
        plan.setFundAccountId(acc.getId());
        plan.setAmount(reqVO.getAmount());
        plan.setCycleType(cycleType);
        plan.setCycleValue(cycleValue);
        plan.setNextExecDate(nextExec);
        plan.setStatus(STATUS_ACTIVE);
        plan.setTotalCount(0);
        plan.setTotalAmount(0L);
        plan.setFailCount(0);
        plan.setConfirmRiskMismatch(Boolean.TRUE.equals(reqVO.getConfirmRiskMismatch()) ? 1 : 0);
        plan.setRemark(reqVO.getRemark());
        return aipPlanManager.createPlanAtomically(plan);
    }

    @Override
    public void pausePlan(Long id) {
        getValidPlan(id);
        aipPlanManager.pausePlanAtomically(id);
    }

    @Override
    public void resumePlan(Long id) {
        AipPlanDO plan = getValidPlan(id);
        LocalDate todayTrading = tradeCalendarService.nextOrSameTradingDay(LocalDate.now());
        LocalDate nextDate = plan.getNextExecDate() != null && !plan.getNextExecDate().isBefore(todayTrading)
                ? plan.getNextExecDate() : todayTrading;
        aipPlanManager.resumePlanAtomically(id, nextDate);
    }

    @Override
    public void terminatePlan(Long id) {
        getValidPlan(id);
        aipPlanManager.terminatePlanAtomically(id);
    }

    @Override
    public AipExecLogDO executeOnce(Long planId) {
        return executeSinglePlanProtected(planId, LocalDate.now(), true);
    }

    @Scheduled(cron = "${sam.aip.cron:0 30 9 * * ?}")
    public void scheduledRunDuePlans() {
        LocalDate today = LocalDate.now();
        if (!tradeCalendarService.isTradingDay(today)) {
            log.debug("[scheduledRunDuePlans] {} 为非交易日，跳过自动定投批处理", today);
            return;
        }
        Map<String, Integer> res = runDuePlans();
        log.info("[scheduledRunDuePlans] 自动定投执行完毕: {}", res);
    }

    @Override
    public Map<String, Integer> runDuePlans() {
        return lockService.executeWithLock("sam:lock:job:aip-due", 2000L, 120_000L,
                "定投批处理正在执行中，请稍后再试", () -> {
                    LocalDate today = LocalDate.now();
                    int success = 0;
                    int failed = 0;
                    long afterId = 0L;
                    while (true) {
                        List<AipPlanDO> batch = aipPlanMapper.selectDueActiveAfterId(today, afterId, BATCH_SCAN_SIZE);
                        if (batch.isEmpty()) {
                            break;
                        }
                        for (AipPlanDO plan : batch) {
                            try {
                                AipExecLogDO execLog = executeSinglePlanProtected(plan.getId(), today, false);
                                if (execLog != null && "SUCCESS".equals(execLog.getStatus())) {
                                    success++;
                                } else {
                                    failed++;
                                }
                            } catch (Exception ex) {
                                failed++;
                                log.warn("[runDuePlans] planId={} unexpected error: {}", plan.getId(), ex.getMessage());
                            }
                        }
                        afterId = batch.get(batch.size() - 1).getId();
                    }
                    Map<String, Integer> summary = new HashMap<>();
                    summary.put("success", success);
                    summary.put("failed", failed);
                    summary.put("total", success + failed);
                    return summary;
                });
    }

    @Override
    public PageResult<AipExecLogDO> getExecLogPage(Long planId, int pageNo, int pageSize) {
        if (planId != null) {
            getValidPlan(planId);
            Page<AipExecLogDO> page = aipExecLogMapper.selectPageByPlanId(planId, pageNo, pageSize);
            return PageResult.of(page.getTotal(), page.getRecords());
        }
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        LambdaQueryWrapper<AipExecLogDO> qw = new LambdaQueryWrapper<AipExecLogDO>()
                .orderByDesc(AipExecLogDO::getId);
        if (!scope.isAllOrg()) {
            String safeOrg = scope.getOrgCode().replace("'", "");
            String ownerCond = scope.isSelfOnly() && scope.getUserId() != null
                    ? " AND owner_user_id = " + scope.getUserId() : "";
            qw.inSql(AipExecLogDO::getPlanId,
                    "SELECT id FROM aip_plan WHERE deleted = 0 AND customer_id IN "
                            + "(SELECT id FROM customer WHERE deleted = 0 AND org_code = '" + safeOrg + "'" + ownerCond + ")");
        }
        Page<AipExecLogDO> page = aipExecLogMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    private AipExecLogDO executeSinglePlanProtected(Long planId, LocalDate runDate, boolean manual) {
        return lockService.executeWithLock("sam:lock:aip:" + planId, 2000L, 30_000L,
                "该定投计划正在扣款处理中，请勿重复操作", () -> {
                    AipPlanDO plan = getValidPlan(planId);
                    if (!STATUS_ACTIVE.equals(plan.getStatus())) {
                        throw ErrorCodeConstants.AIP_STATUS_INVALID.exception("仅定投中状态的计划允许执行扣款");
                    }
                    if (!manual && plan.getNextExecDate() != null && plan.getNextExecDate().isAfter(runDate)) {
                        return null;
                    }
                    LocalDate execTradingDate = tradeCalendarService.nextOrSameTradingDay(runDate);
                    LocalDate periodBase = plan.getNextExecDate() != null && plan.getNextExecDate().isAfter(execTradingDate)
                            ? plan.getNextExecDate() : execTradingDate;
                    LocalDate nextExec = computeNextExecDate(plan.getCycleType(), plan.getCycleValue(), periodBase);

                    OrderCreateReqVO orderReq = new OrderCreateReqVO();
                    orderReq.setBizType(0);
                    orderReq.setCustomerId(plan.getCustomerId());
                    orderReq.setProductId(plan.getProductId());
                    orderReq.setFundAccountId(plan.getFundAccountId());
                    orderReq.setAmount(plan.getAmount());
                    orderReq.setConfirmRiskMismatch(Integer.valueOf(1).equals(plan.getConfirmRiskMismatch()));
                    orderReq.setRemark("定投扣款[" + plan.getPlanNo() + "]");
                    int attemptNo = (plan.getTotalCount() == null ? 0 : plan.getTotalCount())
                            + (plan.getFailCount() == null ? 0 : plan.getFailCount()) + 1;
                    orderReq.setClientReqId("AIP-" + plan.getPlanNo() + "-N" + attemptNo + "-" + execTradingDate);

                    try {
                        // 1. 直接委托交易服务独立完成风控、限额锁与最小原子下单提交
                        OrderRespVO order = tradeOrderService.createOrder(orderReq);
                        String okMsg = "定投扣款成功，已冻结资金并生成申购单 " + order.getOrderNo();
                        return aipPlanManager.recordSuccessNewTx(plan, execTradingDate, nextExec, order, okMsg);
                    } catch (Exception ex) {
                        // 2. 扣款失败隔离：在全新事务写 FAILED 日志并顺延下一周期，不破坏外层批处理
                        String errMsg = truncate(ex.getMessage(), 195);
                        return aipPlanManager.recordFailureNewTx(plan, execTradingDate, nextExec, errMsg);
                    }
                });
    }

    private int normalizeCycleValue(String cycleType, Integer rawVal) {
        if ("DAILY".equals(cycleType)) {
            return 1;
        }
        int val = rawVal == null ? 1 : rawVal;
        if ("WEEKLY".equals(cycleType)) {
            if (val < 1 || val > 7) {
                throw new ServiceException(400, "周定投周期值须在 1~7（周一至周日）之间");
            }
            return val;
        }
        if (val < 1 || val > 28) {
            throw new ServiceException(400, "月定投扣款日须在 1~28 日之间");
        }
        return val;
    }

    private LocalDate computeInitialExecDate(String cycleType, int cycleValue, LocalDate fromDate) {
        LocalDate candidate;
        if ("DAILY".equals(cycleType)) {
            candidate = fromDate;
        } else if ("WEEKLY".equals(cycleType)) {
            DayOfWeek dow = DayOfWeek.of(cycleValue);
            candidate = fromDate.with(TemporalAdjusters.nextOrSame(dow));
        } else {
            YearMonth ym = YearMonth.from(fromDate);
            int dom = Math.min(cycleValue, ym.lengthOfMonth());
            LocalDate thisMonthDay = ym.atDay(dom);
            if (!thisMonthDay.isBefore(fromDate)) {
                candidate = thisMonthDay;
            } else {
                YearMonth nextYm = ym.plusMonths(1);
                candidate = nextYm.atDay(Math.min(cycleValue, nextYm.lengthOfMonth()));
            }
        }
        return tradeCalendarService.nextOrSameTradingDay(candidate);
    }

    private LocalDate computeNextExecDate(String cycleType, Integer rawCycleVal, LocalDate currentBaseDate) {
        int cycleValue = rawCycleVal == null ? 1 : rawCycleVal;
        if ("DAILY".equals(cycleType)) {
            return tradeCalendarService.addTradingDays(currentBaseDate, 1);
        }
        if ("WEEKLY".equals(cycleType)) {
            LocalDate next = currentBaseDate.plusWeeks(1);
            LocalDate aligned = tradeCalendarService.nextOrSameTradingDay(next);
            return aligned.isAfter(currentBaseDate) ? aligned : tradeCalendarService.addTradingDays(currentBaseDate, 1);
        }
        YearMonth nextYm = YearMonth.from(currentBaseDate).plusMonths(1);
        LocalDate next = nextYm.atDay(Math.min(Math.max(1, cycleValue), nextYm.lengthOfMonth()));
        LocalDate aligned = tradeCalendarService.nextOrSameTradingDay(next);
        return aligned.isAfter(currentBaseDate) ? aligned : tradeCalendarService.addTradingDays(currentBaseDate, 1);
    }

    private String nextPlanNo() {
        String key = serialService.dateKey("DT");
        return key + serialService.nextFormatted(key, 8);
    }

    private static String truncate(String s, int max) {
        if (s == null || s.length() <= max) {
            return s;
        }
        return s.substring(0, max);
    }
}
