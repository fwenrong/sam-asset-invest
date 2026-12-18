package com.sam.invest.dividend.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.lock.DistributedLock;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.service.CustomerService;
import com.sam.invest.dividend.controller.vo.DividendMethodChangeReqVO;
import com.sam.invest.dividend.dal.dataobject.DividendDetailDO;
import com.sam.invest.dividend.dal.dataobject.DividendMethodChangeDO;
import com.sam.invest.dividend.dal.dataobject.DividendPlanDO;
import com.sam.invest.dividend.dal.mysql.DividendDetailMapper;
import com.sam.invest.dividend.dal.mysql.DividendMethodChangeMapper;
import com.sam.invest.dividend.dal.mysql.DividendPlanMapper;
import com.sam.invest.dividend.enums.ErrorCodeConstants;
import com.sam.invest.dividend.service.manager.DividendManager;
import com.sam.invest.holding.dal.dataobject.HoldingDO;
import com.sam.invest.holding.service.HoldingService;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.system.enums.ApprovalActionType;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.system.service.approval.ApprovalPolicyChecker;
import com.sam.invest.system.service.scope.DataScopeInfo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem;

/**
 * 分红方案与发放服务（游标分块生成 + 独立短事务隔离发放，避免千万级/百万持有人 OOM 与长事务锁库）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DividendServiceImpl implements DividendService {

    private static final int METHOD_CASH = 0;
    private static final int METHOD_REINVEST = 1;
    private static final int METHOD_BY_CUSTOMER = 2;
    private static final int SHARES_SCALE = 2;
    private static final int CHUNK_SIZE = 500;

    private final DividendPlanMapper planMapper;
    private final DividendDetailMapper detailMapper;
    private final DividendMethodChangeMapper methodChangeMapper;
    private final ProductService productService;
    private final CustomerService customerService;
    private final HoldingService holdingService;
    private final SerialService serialService;
    private final TradeCalendarService tradeCalendarService;
    private final DataScopeService dataScopeService;
    private final ApprovalPolicyChecker approvalPolicyChecker;
    private final DividendManager dividendManager;

    @Override
    public DividendPlanDO createPlan(DividendPlanDO plan) {
        ProductDO product = productService.getValidProduct(plan.getProductId());
        plan.setProductCode(product.getProductCode());
        plan.setProductName(product.getName());
        if (plan.getRecordDate() != null) {
            plan.setRecordDate(tradeCalendarService.nextOrSameTradingDay(plan.getRecordDate()));
        }
        if (plan.getExNavDate() != null) {
            plan.setExNavDate(tradeCalendarService.nextOrSameTradingDay(plan.getExNavDate()));
        }
        if (plan.getPayDate() != null) {
            plan.setPayDate(tradeCalendarService.nextOrSameTradingDay(plan.getPayDate()));
        }
        String fhKey = serialService.dateKey("FH");
        plan.setPlanNo(fhKey + serialService.nextFormatted(fhKey, 5));
        if (plan.getTaxWithholdEnabled() == null) {
            plan.setTaxWithholdEnabled(0);
        }
        if (plan.getPersonalTaxRate() == null) {
            plan.setPersonalTaxRate(new BigDecimal("0.2000"));
        }
        if (plan.getInstitutionTaxRate() == null) {
            plan.setInstitutionTaxRate(BigDecimal.ZERO);
        }
        plan.setXdCheckStatus("PENDING");
        plan.setStatus("DRAFT");
        plan.setCreator(getUsernameOrSystem());
        plan.setUpdater(getUsernameOrSystem());
        return dividendManager.createPlanAtomically(plan);
    }

    @Override
    public void announce(Long planId) {
        getValidPlan(planId);
        dividendManager.announceAtomically(planId, getUsernameOrSystem());
    }

    @Override
    public void generateDetails(Long planId) {
        DividendPlanDO plan = getValidPlan(planId);
        if (!"ANNOUNCED".equals(plan.getStatus())) {
            throw ErrorCodeConstants.PLAN_STATUS_INVALID.exception();
        }

        BigDecimal reinvestNav = productService.getNavOnOrBefore(plan.getProductId(), plan.getExNavDate());
        if ((plan.getMethod() == METHOD_REINVEST || plan.getMethod() == METHOD_BY_CUSTOMER)
                && (reinvestNav == null || reinvestNav.compareTo(BigDecimal.ZERO) <= 0)) {
            throw new ServiceException(400, "缺少可用的除息再投净值");
        }
        XdCheckOutcome xdOutcome = evaluateXdNav(plan);

        List<DividendDetailDO> preparedDetails = new ArrayList<>();
        long afterId = 0L;
        String operator = getUsernameOrSystem();
        boolean withholdTax = Integer.valueOf(1).equals(plan.getTaxWithholdEnabled());
        BigDecimal personalRate = plan.getPersonalTaxRate() != null ? plan.getPersonalTaxRate() : new BigDecimal("0.2000");
        BigDecimal instRate = plan.getInstitutionTaxRate() != null ? plan.getInstitutionTaxRate() : BigDecimal.ZERO;

        while (true) {
            List<HoldingDO> chunk = holdingService.listPositiveHoldingsByProductAfterId(
                    plan.getProductId(), afterId, CHUNK_SIZE);
            if (chunk.isEmpty()) {
                break;
            }
            List<Long> customerIds = chunk.stream().map(HoldingDO::getCustomerId).distinct().toList();
            Map<Long, CustomerDO> customerMap = customerService.getCustomerListByIds(customerIds).stream()
                    .collect(Collectors.toMap(CustomerDO::getId, Function.identity()));

            for (HoldingDO holding : chunk) {
                Long grossAmount = MoneyUtil.toFen(holding.getShares().multiply(plan.getDividendPerUnit()));
                if (grossAmount == null || grossAmount <= 0L) {
                    continue;
                }
                CustomerDO customer = customerMap.get(holding.getCustomerId());
                int custType = (customer != null && customer.getType() != null) ? customer.getType() : 0;
                BigDecimal appliedRate = BigDecimal.ZERO;
                long taxAmount = 0L;
                if (withholdTax) {
                    appliedRate = custType == 1 ? instRate : personalRate;
                    if (appliedRate.compareTo(BigDecimal.ZERO) > 0) {
                        taxAmount = BigDecimal.valueOf(grossAmount)
                                .multiply(appliedRate)
                                .setScale(0, RoundingMode.HALF_UP)
                                .longValue();
                    }
                }
                long netAmount = Math.max(0L, grossAmount - taxAmount);
                int detailMethod = plan.getMethod() == METHOD_BY_CUSTOMER
                        ? (holding.getDividendMethod() == null ? METHOD_CASH : holding.getDividendMethod())
                        : plan.getMethod();
                DividendDetailDO detail = new DividendDetailDO();
                detail.setPlanId(planId);
                detail.setCustomerId(holding.getCustomerId());
                detail.setCustomerName(customer != null ? customer.getName() : String.valueOf(holding.getCustomerId()));
                detail.setHoldingShares(holding.getShares());
                detail.setCustomerType(custType);
                detail.setGrossDividendAmount(grossAmount);
                detail.setTaxRate(appliedRate);
                detail.setTaxAmount(taxAmount);
                detail.setDividendAmount(netAmount);
                detail.setMethod(detailMethod);
                if (detailMethod == METHOD_REINVEST && netAmount > 0L) {
                    detail.setReinvestNav(reinvestNav);
                    detail.setReinvestShares(MoneyUtil.toYuan(netAmount)
                            .divide(reinvestNav, SHARES_SCALE, RoundingMode.HALF_UP));
                }
                detail.setStatus("PENDING");
                preparedDetails.add(detail);
            }
            afterId = chunk.get(chunk.size() - 1).getId();
        }

        if (preparedDetails.isEmpty()) {
            throw ErrorCodeConstants.PLAN_NO_HOLDING.exception();
        }
        dividendManager.saveDetailsAndMarkGeneratedAtomically(
                planId, preparedDetails,
                xdOutcome.preExNav(), xdOutcome.exNav(), xdOutcome.status(), xdOutcome.remark(),
                operator);
    }

    @Override
    public Map<String, Object> verifyExDividendNav(Long planId, boolean strict) {
        DividendPlanDO plan = getValidPlan(planId);
        XdCheckOutcome outcome = evaluateXdNav(plan);
        dividendManager.updateXdCheckAtomically(
                planId, outcome.preExNav(), outcome.exNav(), outcome.status(), outcome.remark(), getUsernameOrSystem());
        if (strict && !"PASSED".equals(outcome.status())) {
            throw new ServiceException(400, "除息日净值扣减校核未通过：" + outcome.remark());
        }
        Map<String, Object> res = new java.util.LinkedHashMap<>();
        res.put("planId", planId);
        res.put("planNo", plan.getPlanNo());
        res.put("exNavDate", plan.getExNavDate() != null ? plan.getExNavDate().toString() : null);
        res.put("dividendPerUnit", plan.getDividendPerUnit());
        res.put("preExNav", outcome.preExNav());
        res.put("exNav", outcome.exNav());
        res.put("expectedExNav", outcome.expectedExNav());
        res.put("xdCheckStatus", outcome.status());
        res.put("xdCheckRemark", outcome.remark());
        return res;
    }

    private record XdCheckOutcome(BigDecimal preExNav, BigDecimal exNav, BigDecimal expectedExNav,
                                  String status, String remark) {
    }

    private XdCheckOutcome evaluateXdNav(DividendPlanDO plan) {
        if (plan.getExNavDate() == null) {
            return new XdCheckOutcome(null, null, null, "WARN", "缺少除息日(exNavDate)");
        }
        BigDecimal preExNav = productService.getNavOnOrBefore(plan.getProductId(), plan.getExNavDate().minusDays(1));
        var officialEx = productService.findOfficialNav(plan.getProductId(), plan.getExNavDate());
        BigDecimal exNav = officialEx != null ? officialEx.getNav()
                : productService.getNavOnOrBefore(plan.getProductId(), plan.getExNavDate());
        if (preExNav == null || exNav == null || preExNav.compareTo(BigDecimal.ZERO) <= 0) {
            return new XdCheckOutcome(preExNav, exNav, null, "WARN",
                    "缺少除息前一日或除息日净值，暂无法校核除息扣减");
        }
        BigDecimal expected = preExNav.subtract(plan.getDividendPerUnit());
        BigDecimal diff = exNav.subtract(expected).abs();
        if (exNav.compareTo(preExNav) >= 0) {
            String msg = "除息日净值(" + exNav + ")未低于前日净值(" + preExNav + ")，疑似尚未扣减分红("
                    + plan.getDividendPerUnit() + ")，理论除息净值=" + expected;
            return new XdCheckOutcome(preExNav, exNav, expected, "WARN", msg);
        }
        if (diff.compareTo(new BigDecimal("0.0500")) > 0) {
            String msg = "除息日净值(" + exNav + ")与理论除息净值(" + expected + ")偏离 " + diff;
            return new XdCheckOutcome(preExNav, exNav, expected, "WARN", msg);
        }
        String msg = "除息日净值扣减校核通过：前日=" + preExNav + "，除息日=" + exNav + "，理论=" + expected;
        return new XdCheckOutcome(preExNav, exNav, expected, "PASSED", msg);
    }

    @Override
    @DistributedLock(prefix = "sam:lock:dividend:pay:", key = "#planId", waitMs = 3000L, leaseMs = 60_000L,
            message = "分红方案正在发放中，请勿重复操作")
    public void pay(Long planId) {
        DividendPlanDO pre = getValidPlan(planId);
        productService.getValidProduct(pre.getProductId());
        approvalPolicyChecker.checkDirectAllowed(ApprovalActionType.DIVIDEND_LARGE_PAY, pre.getTotalAmount(),
                "该分红方案金额触发或策略开启双人复核，请先提交复核工单审批后再发放");
        String operator = getUsernameOrSystem();
        DividendPlanDO plan = dividendManager.claimPlanForPayNewTx(planId, operator);

        long afterId = 0L;
        int failed = 0;
        while (true) {
            List<DividendDetailDO> chunk = detailMapper.selectPendingByPlanAfterId(planId, afterId, CHUNK_SIZE);
            if (chunk.isEmpty()) {
                break;
            }
            for (DividendDetailDO detail : chunk) {
                try {
                    dividendManager.paySingleDetailNewTx(plan, detail, operator);
                } catch (Exception ex) {
                    failed++;
                    log.error("[dividendPay] detailId={} failed: {}", detail.getId(), ex.getMessage(), ex);
                }
            }
            afterId = chunk.get(chunk.size() - 1).getId();
        }
        if (failed > 0) {
            dividendManager.revertPlanToGeneratedNewTx(planId, operator);
            throw new ServiceException(500, "部分分红明细发放失败，方案已回退待重试，失败笔数：" + failed);
        }
    }

    @Override
    public PageResult<DividendPlanDO> getPlanPage(String status, String keyword, Long productId, int pageNo, int pageSize) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        LambdaQueryWrapper<DividendPlanDO> qw = new LambdaQueryWrapper<DividendPlanDO>()
                .eq(StringUtils.hasText(status), DividendPlanDO::getStatus, status)
                .eq(productId != null, DividendPlanDO::getProductId, productId)
                .and(StringUtils.hasText(keyword), w -> w
                        .like(DividendPlanDO::getProductName, keyword)
                        .or().like(DividendPlanDO::getPlanNo, keyword))
                .orderByDesc(DividendPlanDO::getId);
        if (!scope.isAllOrg()) {
            qw.inSql(DividendPlanDO::getProductId,
                    "SELECT id FROM product WHERE deleted = 0 AND org_code = '" + scope.getOrgCode().replace("'", "") + "'");
        }
        if (scope.isProductTypeRestricted()) {
            String ptList = scope.getAllowedProductTypes().stream().map(String::valueOf).collect(Collectors.joining(","));
            qw.inSql(DividendPlanDO::getProductId,
                    "SELECT id FROM product WHERE deleted = 0 AND type IN (" + ptList + ")");
        }
        Page<DividendPlanDO> page = planMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    public List<DividendDetailDO> getDetails(Long planId) {
        getValidPlan(planId);
        return detailMapper.selectByPlanId(planId);
    }

    private DividendPlanDO getValidPlan(Long planId) {
        DividendPlanDO plan = planMapper.selectById(planId);
        if (plan == null) {
            throw ErrorCodeConstants.PLAN_NOT_EXISTS.exception();
        }
        productService.getValidProduct(plan.getProductId());
        return plan;
    }

    @Override
    public DividendMethodChangeDO submitMethodChange(DividendMethodChangeReqVO reqVO) {
        if (StringUtils.hasText(reqVO.getClientReqId())) {
            DividendMethodChangeDO existed = methodChangeMapper.selectByClientReqId(reqVO.getClientReqId());
            if (existed != null) {
                return existed;
            }
        }
        CustomerDO customer = customerService.getValidCustomer(reqVO.getCustomerId());
        ProductDO product = productService.getValidProduct(reqVO.getProductId());
        HoldingDO holding = holdingService.lockOrCreateHolding(customer.getId(), product.getId());
        int currentMethod = holding.getDividendMethod() == null ? METHOD_CASH : holding.getDividendMethod();
        int targetMethod = Integer.valueOf(1).equals(reqVO.getToMethod()) ? METHOD_REINVEST : METHOD_CASH;
        if (currentMethod == targetMethod) {
            throw new ServiceException(400, "当前分红方式已为「" + (targetMethod == 1 ? "红利再投" : "现金分红") + "」，无需变更");
        }
        java.time.LocalDate applyDate = tradeCalendarService.resolveApplyDate();
        java.time.LocalDate effectiveDate = tradeCalendarService.addTradingDays(applyDate, 1);
        String fmKey = serialService.dateKey("FM");
        DividendMethodChangeDO chg = new DividendMethodChangeDO();
        chg.setChangeNo(fmKey + serialService.nextFormatted(fmKey, 8));
        chg.setCustomerId(customer.getId());
        chg.setCustomerName(customer.getName());
        chg.setProductId(product.getId());
        chg.setProductCode(product.getProductCode());
        chg.setProductName(product.getName());
        chg.setFromMethod(currentMethod);
        chg.setToMethod(targetMethod);
        chg.setEffectiveDate(effectiveDate);
        chg.setStatus("PENDING");
        chg.setRemark(reqVO.getRemark());
        chg.setClientReqId(StringUtils.hasText(reqVO.getClientReqId()) ? reqVO.getClientReqId() : null);
        return dividendManager.insertMethodChangeAtomically(chg);
    }

    @Override
    public void applyMethodChange(Long id) {
        DividendMethodChangeDO chg = getValidMethodChange(id);
        dividendManager.applyMethodChangeAtomically(chg, getUsernameOrSystem());
    }

    @Override
    public void cancelMethodChange(Long id) {
        getValidMethodChange(id);
        dividendManager.cancelMethodChangeAtomically(id, getUsernameOrSystem());
    }

    private DividendMethodChangeDO getValidMethodChange(Long id) {
        DividendMethodChangeDO chg = methodChangeMapper.selectById(id);
        if (chg == null) {
            throw new ServiceException(404, "分红方式变更单不存在");
        }
        customerService.getValidCustomer(chg.getCustomerId());
        productService.getValidProduct(chg.getProductId());
        return chg;
    }

    @Override
    public PageResult<DividendMethodChangeDO> getMethodChangePage(Long customerId, Long productId,
                                                                  String status, int pageNo, int pageSize) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        LambdaQueryWrapper<DividendMethodChangeDO> qw = new LambdaQueryWrapper<DividendMethodChangeDO>()
                .eq(customerId != null, DividendMethodChangeDO::getCustomerId, customerId)
                .eq(productId != null, DividendMethodChangeDO::getProductId, productId)
                .eq(StringUtils.hasText(status), DividendMethodChangeDO::getStatus, status)
                .orderByDesc(DividendMethodChangeDO::getId);
        if (!scope.isAllOrg()) {
            String safeOrg = scope.getOrgCode().replace("'", "");
            String ownerCond = scope.isSelfOnly() && scope.getUserId() != null
                    ? " AND owner_user_id = " + scope.getUserId() : "";
            qw.inSql(DividendMethodChangeDO::getCustomerId,
                    "SELECT id FROM customer WHERE deleted = 0 AND org_code = '" + safeOrg + "'" + ownerCond);
        }
        if (scope.isProductTypeRestricted()) {
            String ptList = scope.getAllowedProductTypes().stream().map(String::valueOf).collect(Collectors.joining(","));
            qw.inSql(DividendMethodChangeDO::getProductId,
                    "SELECT id FROM product WHERE deleted = 0 AND type IN (" + ptList + ")");
        }
        Page<DividendMethodChangeDO> page = methodChangeMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        return PageResult.of(page.getTotal(), page.getRecords());
    }
}
