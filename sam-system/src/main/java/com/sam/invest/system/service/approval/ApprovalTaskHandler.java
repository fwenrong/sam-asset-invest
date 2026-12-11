package com.sam.invest.system.service.approval;

import com.sam.invest.system.dal.dataobject.ApprovalRequestDO;

/**
 * 轻量级复核工作流动作扩展点（由下游业务域注册 Spring Bean，保持模块化零循环依赖）。
 */
public interface ApprovalTaskHandler {

    /** 对应的复核动作编码 {@link com.sam.invest.system.enums.ApprovalActionType} */
    String actionType();

    /**
     * Maker 提交工单前校验业务状态、权限范围并捕获变更前快照。
     */
    ApprovalPreparedTask prepare(String payloadJson, String reason);

    /**
     * Checker 审批通过后在事务内执行真实业务动作并返回变更后快照。
     */
    ApprovalExecutionResult execute(ApprovalRequestDO request);
}
