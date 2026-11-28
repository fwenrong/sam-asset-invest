package com.sam.invest.dividend.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.dividend.dal.dataobject.DividendDetailDO;
import com.sam.invest.dividend.dal.dataobject.DividendPlanDO;
import com.sam.invest.dividend.dal.mysql.DividendDetailMapper;
import com.sam.invest.dividend.dal.mysql.DividendPlanMapper;
import com.sam.invest.dividend.enums.ErrorCodeConstants;
import com.sam.invest.holding.service.HoldingService;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.settlement.service.SettlementService;
import com.sam.invest.ta.service.TaService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

import static com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem;

@Service
@RequiredArgsConstructor
public class DividendServiceImpl implements DividendService {

    private static final int METHOD_CASH = 0;
    private static final int METHOD_REINVEST = 1;
    private static final int SHARES_SCALE = 2;

    private final DividendPlanMapper planMapper;
    private final DividendDetailMapper detailMapper;
    private final ProductService productService;
    private final HoldingService holdingService;
    private final SettlementService settlementService;
    private final TaService taService;
    private final SerialService serialService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DividendPlanDO createPlan(DividendPlanDO plan) {
        ProductDO product = productService.getValidProduct(plan.getProductId());
        plan.setProductCode(product.getProductCode());
        plan.setProductName(product.getName());
        plan.setPlanNo("FH" + serialService.nextFormatted(serialService.dateKey("FH"), 3));
        plan.setStatus("DRAFT");
        plan.setCreator(getUsernameOrSystem());
        plan.setUpdater(getUsernameOrSystem());
        planMapper.insert(plan);
        return plan;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void announce(Long planId) {
        // 条件状态守卫（并发双公告安全）
        if (!claimStatus(planId, "DRAFT", "ANNOUNCED")) {
            throw ErrorCodeConstants.PLAN_STATUS_INVALID.exception();
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void generateDetails(Long planId) {
        DividendPlanDO plan = getValidPlan(planId);
        // 条件状态守卫：并发双生成 → 明细翻倍（uk_plan_customer 兜底 + 守卫先占位）
        if (!claimStatus(planId, "ANNOUNCED", "GENERATED")) {
            throw ErrorCodeConstants.PLAN_STATUS_INVALID.exception();
        }
        // 该产品的有效持仓（登记日快照，MVP 直接取当前持仓）
        List<com.sam.invest.holding.controller.vo.HoldingRespVO> productHoldings =
                holdingService.getHoldingsByProduct(plan.getProductId()).stream()
                        .filter(h -> h.getShares().compareTo(BigDecimal.ZERO) > 0)
                        .toList();
        if (productHoldings.isEmpty()) {
            throw ErrorCodeConstants.PLAN_NO_HOLDING.exception();
        }

        // 再投适用净值 = 除息净值日净值；缺失时回退产品最新净值
        ProductDO product = productService.getValidProduct(plan.getProductId());
        BigDecimal reinvestNav = product.getNav();

        long totalAmount = 0L;
        for (var holding : productHoldings) {
            DividendDetailDO detail = new DividendDetailDO();
            detail.setPlanId(planId);
            detail.setCustomerId(holding.getCustomerId());
            detail.setCustomerName(holding.getCustomerName());
            detail.setHoldingShares(holding.getShares());
            // 分红金额（分）= 登记份额 × 每份额分红（元），HALF_UP 取分为止
            Long amount = MoneyUtil.toFen(holding.getShares().multiply(plan.getDividendPerUnit()));
            detail.setDividendAmount(amount);
            if (plan.getMethod() == METHOD_REINVEST) {
                detail.setReinvestNav(reinvestNav);
                detail.setReinvestShares(MoneyUtil.toYuan(amount)
                        .divide(reinvestNav, SHARES_SCALE, RoundingMode.HALF_UP));
            }
            detail.setStatus("PENDING");
            detailMapper.insert(detail);
            totalAmount += amount;
        }
        // 定向列更新分红总额（不整实体回写）
        planMapper.update(null, new LambdaUpdateWrapper<DividendPlanDO>()
                .eq(DividendPlanDO::getId, planId)
                .set(DividendPlanDO::getTotalAmount, totalAmount)
                .set(DividendPlanDO::getUpdater, getUsernameOrSystem()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void pay(Long planId) {
        DividendPlanDO plan = getValidPlan(planId);
        // 条件状态守卫：并发双发 → 红利再投份额翻倍（资金级）。先占位 GENERATED→PAID，
        // 同事务内处理全部明细；任一明细失败整体回滚（含占位），可安全重试。
        if (!claimStatus(planId, "GENERATED", "PAID")) {
            throw ErrorCodeConstants.PLAN_STATUS_INVALID.exception();
        }
        String operator = getUsernameOrSystem();
        List<DividendDetailDO> details = detailMapper.selectByPlanId(planId);
        for (DividendDetailDO detail : details) {
            if ("PAID".equals(detail.getStatus())) {
                continue;
            }
            if (plan.getMethod() == METHOD_CASH) {
                // 现金分红：生成返款单走清算（uk_div_detail 兜底并发）
                settlementService.createDividendBill(detail.getId(), detail.getCustomerId(),
                        detail.getCustomerName(), plan.getProductId(), detail.getDividendAmount());
            } else {
                // 红利再投：按除息净值折算份额，写 TA 确认 + 台账（行锁内）+ 持仓
                taService.reinvestForDividend(plan.getId(), plan.getPlanNo(), detail.getCustomerId(),
                        detail.getCustomerName(), plan.getProductId(), detail.getDividendAmount(),
                        detail.getReinvestNav(), operator);
            }
            detail.setStatus("PAID");
            detail.setUpdater(operator);
            detailMapper.updateById(detail);
        }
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
        Page<DividendPlanDO> page = planMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<DividendPlanDO>()
                        .eq(StringUtils.hasText(status), DividendPlanDO::getStatus, status)
                        .eq(productId != null, DividendPlanDO::getProductId, productId)
                        .and(StringUtils.hasText(keyword), w -> w
                                .like(DividendPlanDO::getProductName, keyword)
                                .or().like(DividendPlanDO::getPlanNo, keyword))
                        .orderByDesc(DividendPlanDO::getId));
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
}
