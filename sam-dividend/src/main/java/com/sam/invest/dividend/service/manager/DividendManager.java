package com.sam.invest.dividend.service.manager;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.sam.invest.dividend.dal.dataobject.DividendDetailDO;
import com.sam.invest.dividend.dal.dataobject.DividendMethodChangeDO;
import com.sam.invest.dividend.dal.dataobject.DividendPlanDO;
import com.sam.invest.dividend.dal.mysql.DividendDetailMapper;
import com.sam.invest.dividend.dal.mysql.DividendMethodChangeMapper;
import com.sam.invest.dividend.dal.mysql.DividendPlanMapper;
import com.sam.invest.dividend.enums.ErrorCodeConstants;
import com.sam.invest.holding.service.HoldingService;
import com.sam.invest.settlement.service.SettlementService;
import com.sam.invest.ta.service.TaService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 分红方案与发放原子事务 Manager：承载条件状态更新、明细落库与逐笔 REQUIRES_NEW 发放隔离。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DividendManager {

    private static final int METHOD_CASH = 0;

    private final DividendPlanMapper planMapper;
    private final DividendDetailMapper detailMapper;
    private final DividendMethodChangeMapper methodChangeMapper;
    private final HoldingService holdingService;
    private final SettlementService settlementService;
    private final TaService taService;

    @Transactional(rollbackFor = Exception.class)
    public DividendPlanDO createPlanAtomically(DividendPlanDO plan) {
        planMapper.insert(plan);
        return plan;
    }

    @Transactional(rollbackFor = Exception.class)
    public String upsertPlanFromOfdAtomically(DividendPlanDO candidate, String operator) {
        DividendPlanDO existing = planMapper.selectOne(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<DividendPlanDO>()
                        .eq(DividendPlanDO::getPlanNo, candidate.getPlanNo()));
        if (existing == null) {
            planMapper.insert(candidate);
            return "CREATED";
        }
        if ("GENERATED".equals(existing.getStatus()) || "PAID".equals(existing.getStatus())) {
            return "SKIPPED";
        }
        planMapper.update(null, new LambdaUpdateWrapper<DividendPlanDO>()
                .eq(DividendPlanDO::getId, existing.getId())
                .in(DividendPlanDO::getStatus, "DRAFT", "ANNOUNCED")
                .set(DividendPlanDO::getRecordDate, candidate.getRecordDate())
                .set(DividendPlanDO::getExNavDate, candidate.getExNavDate())
                .set(DividendPlanDO::getPayDate, candidate.getPayDate())
                .set(DividendPlanDO::getDividendPerUnit, candidate.getDividendPerUnit())
                .set(DividendPlanDO::getMethod, candidate.getMethod())
                .set(DividendPlanDO::getStatus, candidate.getStatus())
                .set(DividendPlanDO::getRemark, candidate.getRemark())
                .set(DividendPlanDO::getUpdater, operator));
        return "UPDATED";
    }

    @Transactional(rollbackFor = Exception.class)
    public void announceAtomically(Long planId, String operator) {
        if (!claimStatus(planId, "DRAFT", "ANNOUNCED", operator)) {
            throw ErrorCodeConstants.PLAN_STATUS_INVALID.exception();
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void saveDetailsAndMarkGeneratedAtomically(Long planId, List<DividendDetailDO> preparedDetails,
                                                     java.math.BigDecimal preExNav, java.math.BigDecimal exNav,
                                                     String xdCheckStatus, String xdCheckRemark,
                                                     String operator) {
        if (!claimStatus(planId, "ANNOUNCED", "GENERATED", operator)) {
            throw ErrorCodeConstants.PLAN_STATUS_INVALID.exception();
        }
        long totalGrossAmount = 0L;
        long totalTaxAmount = 0L;
        long totalAmount = 0L;
        long detailCount = 0L;
        for (DividendDetailDO detail : preparedDetails) {
            try {
                detailMapper.insert(detail);
                totalGrossAmount += detail.getGrossDividendAmount() != null
                        ? detail.getGrossDividendAmount() : detail.getDividendAmount();
                totalTaxAmount += detail.getTaxAmount() != null ? detail.getTaxAmount() : 0L;
                totalAmount += detail.getDividendAmount();
                detailCount++;
            } catch (DuplicateKeyException ex) {
                log.debug("[generateDetails] duplicate skipped planId={}, customerId={}",
                        planId, detail.getCustomerId());
            }
        }
        if (detailCount == 0L) {
            throw ErrorCodeConstants.PLAN_NO_HOLDING.exception();
        }
        planMapper.update(null, new LambdaUpdateWrapper<DividendPlanDO>()
                .eq(DividendPlanDO::getId, planId)
                .set(DividendPlanDO::getTotalGrossAmount, totalGrossAmount)
                .set(DividendPlanDO::getTotalTaxAmount, totalTaxAmount)
                .set(DividendPlanDO::getTotalAmount, totalAmount)
                .set(DividendPlanDO::getPreExNav, preExNav)
                .set(DividendPlanDO::getExNav, exNav)
                .set(DividendPlanDO::getXdCheckStatus, xdCheckStatus)
                .set(DividendPlanDO::getXdCheckRemark, xdCheckRemark)
                .set(DividendPlanDO::getUpdater, operator));
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateXdCheckAtomically(Long planId, java.math.BigDecimal preExNav, java.math.BigDecimal exNav,
                                        String xdCheckStatus, String xdCheckRemark, String operator) {
        planMapper.update(null, new LambdaUpdateWrapper<DividendPlanDO>()
                .eq(DividendPlanDO::getId, planId)
                .set(DividendPlanDO::getPreExNav, preExNav)
                .set(DividendPlanDO::getExNav, exNav)
                .set(DividendPlanDO::getXdCheckStatus, xdCheckStatus)
                .set(DividendPlanDO::getXdCheckRemark, xdCheckRemark)
                .set(DividendPlanDO::getUpdater, operator));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public DividendPlanDO claimPlanForPayNewTx(Long planId, String operator) {
        DividendPlanDO p = planMapper.selectById(planId);
        if (p == null) {
            throw ErrorCodeConstants.PLAN_NOT_EXISTS.exception();
        }
        if (!claimStatus(planId, "GENERATED", "PAID", operator)) {
            throw ErrorCodeConstants.PLAN_STATUS_INVALID.exception();
        }
        return p;
    }

    /** 部分明细发放失败时将方案回退为 GENERATED，便于排障后仅补发未成功的 PENDING 明细 */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void revertPlanToGeneratedNewTx(Long planId, String operator) {
        claimStatus(planId, "PAID", "GENERATED", operator);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void paySingleDetailNewTx(DividendPlanDO plan, DividendDetailDO detail, String operator) {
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
    }

    @Transactional(rollbackFor = Exception.class)
    public DividendMethodChangeDO insertMethodChangeAtomically(DividendMethodChangeDO chg) {
        methodChangeMapper.insert(chg);
        return chg;
    }

    @Transactional(rollbackFor = Exception.class)
    public void applyMethodChangeAtomically(DividendMethodChangeDO chg, String operator) {
        int rows = methodChangeMapper.update(null, new LambdaUpdateWrapper<DividendMethodChangeDO>()
                .eq(DividendMethodChangeDO::getId, chg.getId())
                .eq(DividendMethodChangeDO::getStatus, "PENDING")
                .set(DividendMethodChangeDO::getStatus, "APPLIED")
                .set(DividendMethodChangeDO::getAppliedTime, LocalDateTime.now())
                .set(DividendMethodChangeDO::getUpdater, operator));
        if (rows == 0) {
            throw ErrorCodeConstants.PLAN_STATUS_INVALID.exception("仅待生效状态的变更单可确认生效");
        }
        holdingService.updateDividendMethod(chg.getCustomerId(), chg.getProductId(), chg.getToMethod());
    }

    @Transactional(rollbackFor = Exception.class)
    public void cancelMethodChangeAtomically(Long id, String operator) {
        int rows = methodChangeMapper.update(null, new LambdaUpdateWrapper<DividendMethodChangeDO>()
                .eq(DividendMethodChangeDO::getId, id)
                .eq(DividendMethodChangeDO::getStatus, "PENDING")
                .set(DividendMethodChangeDO::getStatus, "CANCELLED")
                .set(DividendMethodChangeDO::getUpdater, operator));
        if (rows == 0) {
            throw ErrorCodeConstants.PLAN_STATUS_INVALID.exception("仅待生效状态的变更单可撤销");
        }
    }

    private boolean claimStatus(Long planId, String from, String to, String operator) {
        return planMapper.update(null, new LambdaUpdateWrapper<DividendPlanDO>()
                .eq(DividendPlanDO::getId, planId)
                .eq(DividendPlanDO::getStatus, from)
                .set(DividendPlanDO::getStatus, to)
                .set(DividendPlanDO::getUpdater, operator)) > 0;
    }
}
