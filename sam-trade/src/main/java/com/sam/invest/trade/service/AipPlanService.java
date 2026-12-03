package com.sam.invest.trade.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.trade.controller.vo.AipPlanCreateReqVO;
import com.sam.invest.trade.dal.dataobject.AipExecLogDO;
import com.sam.invest.trade.dal.dataobject.AipPlanDO;

import java.util.Map;

/**
 * 基金定投计划服务。
 */
public interface AipPlanService {

    PageResult<AipPlanDO> getPlanPage(Long customerId, String status, String keyword, int pageNo, int pageSize);

    AipPlanDO getValidPlan(Long id);

    AipPlanDO createPlan(AipPlanCreateReqVO reqVO);

    void pausePlan(Long id);

    void resumePlan(Long id);

    void terminatePlan(Long id);

    /** 立即执行一期定投扣款（手工触发或测试验证，生成申购订单并推进下一交易扣款日） */
    AipExecLogDO executeOnce(Long planId);

    /** 扫描并执行全部到期 ACTIVE 定投计划（支持调度或管理台手动触发） */
    Map<String, Integer> runDuePlans();

    PageResult<AipExecLogDO> getExecLogPage(Long planId, int pageNo, int pageSize);
}
