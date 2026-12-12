package com.sam.invest.trade.service.manager;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.sam.invest.trade.controller.vo.OrderRespVO;
import com.sam.invest.trade.dal.dataobject.AipExecLogDO;
import com.sam.invest.trade.dal.dataobject.AipPlanDO;
import com.sam.invest.trade.dal.mysql.AipExecLogMapper;
import com.sam.invest.trade.dal.mysql.AipPlanMapper;
import com.sam.invest.trade.enums.ErrorCodeConstants;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;

/**
 * 基金定投计划原子事务 Manager：承载定投计划状态变更及单期 REQUIRES_NEW 扣款结果记录。
 */
@Component
@RequiredArgsConstructor
public class AipPlanManager {

    private static final String STATUS_ACTIVE = "ACTIVE";
    private static final String STATUS_PAUSED = "PAUSED";
    private static final String STATUS_TERMINATED = "TERMINATED";

    private final AipPlanMapper aipPlanMapper;
    private final AipExecLogMapper aipExecLogMapper;

    @Transactional(rollbackFor = Exception.class)
    public AipPlanDO createPlanAtomically(AipPlanDO plan) {
        aipPlanMapper.insert(plan);
        return plan;
    }

    @Transactional(rollbackFor = Exception.class)
    public void pausePlanAtomically(Long id) {
        int rows = aipPlanMapper.update(null, new LambdaUpdateWrapper<AipPlanDO>()
                .eq(AipPlanDO::getId, id)
                .eq(AipPlanDO::getStatus, STATUS_ACTIVE)
                .set(AipPlanDO::getStatus, STATUS_PAUSED));
        if (rows == 0) {
            throw ErrorCodeConstants.AIP_STATUS_INVALID.exception("仅定投中状态的计划可暂停");
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void resumePlanAtomically(Long id, LocalDate nextDate) {
        int rows = aipPlanMapper.update(null, new LambdaUpdateWrapper<AipPlanDO>()
                .eq(AipPlanDO::getId, id)
                .eq(AipPlanDO::getStatus, STATUS_PAUSED)
                .set(AipPlanDO::getStatus, STATUS_ACTIVE)
                .set(AipPlanDO::getNextExecDate, nextDate));
        if (rows == 0) {
            throw ErrorCodeConstants.AIP_STATUS_INVALID.exception("仅已暂停状态的计划可恢复");
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void terminatePlanAtomically(Long id) {
        int rows = aipPlanMapper.update(null, new LambdaUpdateWrapper<AipPlanDO>()
                .eq(AipPlanDO::getId, id)
                .in(AipPlanDO::getStatus, STATUS_ACTIVE, STATUS_PAUSED)
                .set(AipPlanDO::getStatus, STATUS_TERMINATED));
        if (rows == 0) {
            throw ErrorCodeConstants.AIP_STATUS_INVALID.exception("计划已终止，无需重复操作");
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public AipExecLogDO recordSuccessNewTx(AipPlanDO plan, LocalDate execDate, LocalDate nextExec,
                                            OrderRespVO order, String msg) {
        int nextTotal = (plan.getTotalCount() == null ? 0 : plan.getTotalCount()) + 1;
        long nextAmt = (plan.getTotalAmount() == null ? 0L : plan.getTotalAmount()) + plan.getAmount();
        aipPlanMapper.update(null, new LambdaUpdateWrapper<AipPlanDO>()
                .eq(AipPlanDO::getId, plan.getId())
                .set(AipPlanDO::getTotalCount, nextTotal)
                .set(AipPlanDO::getTotalAmount, nextAmt)
                .set(AipPlanDO::getFailCount, 0)
                .set(AipPlanDO::getLastExecDate, execDate)
                .set(AipPlanDO::getNextExecDate, nextExec)
                .set(AipPlanDO::getLastExecStatus, "SUCCESS")
                .set(AipPlanDO::getLastExecMsg, truncate(msg, 195)));

        AipExecLogDO logDO = new AipExecLogDO();
        logDO.setPlanId(plan.getId());
        logDO.setPlanNo(plan.getPlanNo());
        logDO.setExecDate(execDate);
        logDO.setStatus("SUCCESS");
        logDO.setOrderId(order.getId());
        logDO.setOrderNo(order.getOrderNo());
        logDO.setAmount(plan.getAmount());
        logDO.setMessage(truncate(msg, 195));
        aipExecLogMapper.insert(logDO);
        return logDO;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public AipExecLogDO recordFailureNewTx(AipPlanDO plan, LocalDate execDate, LocalDate nextExec, String errMsg) {
        int nextFail = (plan.getFailCount() == null ? 0 : plan.getFailCount()) + 1;
        aipPlanMapper.update(null, new LambdaUpdateWrapper<AipPlanDO>()
                .eq(AipPlanDO::getId, plan.getId())
                .set(AipPlanDO::getFailCount, nextFail)
                .set(AipPlanDO::getLastExecDate, execDate)
                .set(AipPlanDO::getNextExecDate, nextExec)
                .set(AipPlanDO::getLastExecStatus, "FAILED")
                .set(AipPlanDO::getLastExecMsg, errMsg));

        AipExecLogDO logDO = new AipExecLogDO();
        logDO.setPlanId(plan.getId());
        logDO.setPlanNo(plan.getPlanNo());
        logDO.setExecDate(execDate);
        logDO.setStatus("FAILED");
        logDO.setAmount(plan.getAmount());
        logDO.setMessage(errMsg);
        aipExecLogMapper.insert(logDO);
        return logDO;
    }

    private static String truncate(String s, int max) {
        return s != null && s.length() > max ? s.substring(0, max) : s;
    }
}
