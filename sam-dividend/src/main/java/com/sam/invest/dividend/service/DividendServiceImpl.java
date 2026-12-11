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
import com.sam.invest.holding.dal.dataobject.HoldingDO;
import com.sam.invest.holding.service.HoldingService;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.settlement.service.SettlementService;
import com.sam.invest.system.enums.ApprovalActionType;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.system.service.approval.ApprovalPolicyChecker;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.ta.service.TaService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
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
    private final SettlementService settlementService;
    private final TaService taService;
    private final SerialService serialService;
    private final TradeCalendarService tradeCalendarService;
    private final DataScopeService dataScopeService;
    private final ApprovalPolicyChecker approvalPolicyChecker;
    private final TransactionTemplate requiresNewTx;

    public DividendServiceImpl(DividendPlanMapper planMapper,
                               DividendDetailMapper detailMapper,
                               DividendMethodChangeMapper methodChangeMapper,
                               ProductService productService,
                               CustomerService customerService,
                               HoldingService holdingService,
                               SettlementService settlementService,
                               TaService taService,
                               SerialService serialService,
                               TradeCalendarService tradeCalendarService,
                               DataScopeService dataScopeService,
                               ApprovalPolicyChecker approvalPolicyChecker,
                               PlatformTransactionManager transactionManager) {
        this.planMapper = planMapper;
        this.detailMapper = detailMapper;
        this.methodChangeMapper = methodChangeMapper;
        this.productService = productService;
        this.customerService = customerService;
        this.holdingService = holdingService;
        this.settlementService = settlementService;
        this.taService = taService;
        this.serialService = serialService;
        this.tradeCalendarService = tradeCalendarService;
        this.dataScopeService = dataScopeService;
        this.approvalPolicyChecker = approvalPolicyChecker;
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.requiresNewTx = template;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DividendPlanDO createPlan(DividendPlanDO plan) {
        ProductDO product = productService.getValidProduct(plan.getProductId());
        plan.setProductCode(product.getProductCode());
        plan.setProductName(product.getName());
        // 分红登记日/除息净值日/发放日若落在非交易日，按交易日历自动顺延至最近开市交易日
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
        plan.setStatus("DRAFT");
        plan.setCreator(getUsernameOrSystem());
        plan.setUpdater(getUsernameOrSystem());
        planMapper.insert(plan);
        return plan;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void announce(Long planId) {
        if (!claimStatus(planId, "DRAFT", "ANNOUNCED")) {
            throw ErrorCodeConstants.PLAN_STATUS_INVALID.exception();
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void generateDetails(Long planId) {
        DividendPlanDO plan = getValidPlan(planId);
        if (!claimStatus(planId, "ANNOUNCED", "GENERATED")) {
            throw ErrorCodeConstants.PLAN_STATUS_INVALID.exception();
        }

        // 优先取除息净值日（含）及之前的最新历史净值，缺失时回退产品最新净值
        BigDecimal reinvestNav = productService.getNavOnOrBefore(plan.getProductId(), plan.getExNavDate());
        if ((plan.getMethod() == METHOD_REINVEST || plan.getMethod() == METHOD_BY_CUSTOMER)
                && (reinvestNav == null || reinvestNav.compareTo(BigDecimal.ZERO) <= 0)) {
            throw new ServiceException(400, "缺少可用的除息再投净值");
        }

        long totalAmount = 0L;
        long detailCount = 0L;
        long afterId = 0L;
        String operator = getUsernameOrSystem();

        // 游标分块扫描有效持仓，避免全量加载持仓与市值计算导致 OOM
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
                Long amount = MoneyUtil.toFen(holding.getShares().multiply(plan.getDividendPerUnit()));
                if (amount == null || amount <= 0L) {
                    continue;
                }
                CustomerDO customer = customerMap.get(holding.getCustomerId());
                int detailMethod = plan.getMethod() == METHOD_BY_CUSTOMER
                        ? (holding.getDividendMethod() == null ? METHOD_CASH : holding.getDividendMethod())
                        : plan.getMethod();
                DividendDetailDO detail = new DividendDetailDO();
                detail.setPlanId(planId);
                detail.setCustomerId(holding.getCustomerId());
                detail.setCustomerName(customer != null ? customer.getName() : String.valueOf(holding.getCustomerId()));
                detail.setHoldingShares(holding.getShares());
                detail.setDividendAmount(amount);
                detail.setMethod(detailMethod);
                if (detailMethod == METHOD_REINVEST) {
                    detail.setReinvestNav(reinvestNav);
                    detail.setReinvestShares(MoneyUtil.toYuan(amount)
                            .divide(reinvestNav, SHARES_SCALE, RoundingMode.HALF_UP));
                }
                detail.setStatus("PENDING");
                try {
                    detailMapper.insert(detail);
                    totalAmount += amount;
                    detailCount++;
                } catch (DuplicateKeyException ex) {
                    log.debug("[generateDetails] duplicate skipped planId={}, customerId={}",
                            planId, holding.getCustomerId());
                }
            }
            afterId = chunk.get(chunk.size() - 1).getId();
        }

        if (detailCount == 0L) {
            throw ErrorCodeConstants.PLAN_NO_HOLDING.exception();
        }
        planMapper.update(null, new LambdaUpdateWrapper<DividendPlanDO>()
                .eq(DividendPlanDO::getId, planId)
                .set(DividendPlanDO::getTotalAmount, totalAmount)
                .set(DividendPlanDO::getUpdater, operator));
    }

    /**
     * 发放分红：短事务原子占位 GENERATED→PAID 防并发双发，随后游标分块、逐笔独立事务执行，
     * 避免百万持有人大单事务拖死连接池与 undo log。
     */
    @Override
    @DistributedLock(prefix = "sam:lock:dividend:pay:", key = "#planId", waitMs = 3000L, leaseMs = 60_000L,
            message = "分红方案正在发放中，请勿重复操作")
    public void pay(Long planId) {
        DividendPlanDO pre = getValidPlan(planId);
        productService.getValidProduct(pre.getProductId());
        approvalPolicyChecker.checkDirectAllowed(ApprovalActionType.DIVIDEND_LARGE_PAY, pre.getTotalAmount(),
                "该分红方案金额触发或策略开启双人复核，请先提交复核工单审批后再发放");
        DividendPlanDO plan = requiresNewTx.execute(status -> {
            DividendPlanDO p = getValidPlan(planId);
            if (!claimStatus(planId, "GENERATED", "PAID")) {
                throw ErrorCodeConstants.PLAN_STATUS_INVALID.exception();
            }
            return p;
        });

        String operator = getUsernameOrSystem();
        long afterId = 0L;
        int failed = 0;
        while (true) {
            List<DividendDetailDO> chunk = detailMapper.selectPendingByPlanAfterId(planId, afterId, CHUNK_SIZE);
            if (chunk.isEmpty()) {
                break;
            }
            for (DividendDetailDO detail : chunk) {
                try {
                    paySingleDetail(plan, detail, operator);
                } catch (Exception ex) {
                    failed++;
                    log.error("[dividendPay] detailId={} failed: {}", detail.getId(), ex.getMessage(), ex);
                }
            }
            afterId = chunk.get(chunk.size() - 1).getId();
        }
        if (failed > 0) {
            throw new ServiceException(500, "部分分红明细发放失败，失败笔数：" + failed);
        }
    }

    private void paySingleDetail(DividendPlanDO plan, DividendDetailDO detail, String operator) {
        requiresNewTx.executeWithoutResult(status -> {
            // 条件更新守卫占位当前明细，防止重入双发
            int claimed = detailMapper.update(null, new LambdaUpdateWrapper<DividendDetailDO>()
                    .eq(DividendDetailDO::getId, detail.getId())
                    .eq(DividendDetailDO::getStatus, "PENDING")
                    .set(DividendDetailDO::getStatus, "PAID")
                    .set(DividendDetailDO::getUpdater, operator));
            if (claimed == 0) {
                return;
            }
            int detailMethod = detail.getMethod() != null ? detail.getMethod() : plan.getMethod();
            if (detailMethod == METHOD_CASH) {
                settlementService.createDividendBill(detail.getId(), detail.getCustomerId(),
                        detail.getCustomerName(), plan.getProductId(), detail.getDividendAmount());
            } else {
                taService.reinvestForDividend(plan.getId(), plan.getPlanNo(), detail.getCustomerId(),
                        detail.getCustomerName(), plan.getProductId(), detail.getDividendAmount(),
                        detail.getReinvestNav(), operator);
            }
        });
    }

    /** 条件状态守卫：UPDATE ... WHERE status = 期望原态，占位成功返回 true */
    private boolean claimStatus(Long planId, String from, String to) {
        return planMapper.update(null, new LambdaUpdateWrapper<DividendPlanDO>()
                .eq(DividendPlanDO::getId, planId)
                .eq(DividendPlanDO::getStatus, from)
                .set(DividendPlanDO::getStatus, to)
                .set(DividendPlanDO::getUpdater, getUsernameOrSystem())) > 0;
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
        return detailMapper.selectByPlanId(planId);
    }

    private DividendPlanDO getValidPlan(Long planId) {
        DividendPlanDO plan = planMapper.selectById(planId);
        if (plan == null) {
            throw ErrorCodeConstants.PLAN_NOT_EXISTS.exception();
        }
        return plan;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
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
        methodChangeMapper.insert(chg);
        return chg;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void applyMethodChange(Long id) {
        DividendMethodChangeDO chg = methodChangeMapper.selectById(id);
        if (chg == null) {
            throw new ServiceException(404, "分红方式变更单不存在");
        }
        int rows = methodChangeMapper.update(null, new LambdaUpdateWrapper<DividendMethodChangeDO>()
                .eq(DividendMethodChangeDO::getId, id)
                .eq(DividendMethodChangeDO::getStatus, "PENDING")
                .set(DividendMethodChangeDO::getStatus, "APPLIED")
                .set(DividendMethodChangeDO::getAppliedTime, java.time.LocalDateTime.now())
                .set(DividendMethodChangeDO::getUpdater, getUsernameOrSystem()));
        if (rows == 0) {
            throw ErrorCodeConstants.PLAN_STATUS_INVALID.exception("仅待生效状态的变更单可确认生效");
        }
        holdingService.updateDividendMethod(chg.getCustomerId(), chg.getProductId(), chg.getToMethod());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelMethodChange(Long id) {
        int rows = methodChangeMapper.update(null, new LambdaUpdateWrapper<DividendMethodChangeDO>()
                .eq(DividendMethodChangeDO::getId, id)
                .eq(DividendMethodChangeDO::getStatus, "PENDING")
                .set(DividendMethodChangeDO::getStatus, "CANCELLED")
                .set(DividendMethodChangeDO::getUpdater, getUsernameOrSystem()));
        if (rows == 0) {
            throw ErrorCodeConstants.PLAN_STATUS_INVALID.exception("仅待生效状态的变更单可撤销");
        }
    }

    @Override
    public PageResult<DividendMethodChangeDO> getMethodChangePage(Long customerId, Long productId,
                                                                  String status, int pageNo, int pageSize) {
        Page<DividendMethodChangeDO> page = methodChangeMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<DividendMethodChangeDO>()
                        .eq(customerId != null, DividendMethodChangeDO::getCustomerId, customerId)
                        .eq(productId != null, DividendMethodChangeDO::getProductId, productId)
                        .eq(StringUtils.hasText(status), DividendMethodChangeDO::getStatus, status)
                        .orderByDesc(DividendMethodChangeDO::getId));
        return PageResult.of(page.getTotal(), page.getRecords());
    }
}
