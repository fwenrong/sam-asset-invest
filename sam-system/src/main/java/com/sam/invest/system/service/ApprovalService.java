package com.sam.invest.system.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.system.controller.approval.vo.ApprovalDecisionReqVO;
import com.sam.invest.system.controller.approval.vo.ApprovalPageReqVO;
import com.sam.invest.system.controller.approval.vo.ApprovalPolicyUpdateReqVO;
import com.sam.invest.system.controller.approval.vo.ApprovalSubmitReqVO;
import com.sam.invest.system.dal.dataobject.ApprovalPolicyDO;
import com.sam.invest.system.dal.dataobject.ApprovalRequestDO;

import java.util.List;

/**
 * 双人复核工作流服务。
 */
public interface ApprovalService {

    /** 经办人（Maker）提交复核工单 */
    ApprovalRequestDO submit(ApprovalSubmitReqVO reqVO);

    /** 复核人（Checker != Maker）审批通过并触发真实业务执行 */
    ApprovalRequestDO approve(ApprovalDecisionReqVO reqVO);

    /** 复核人（Checker != Maker）驳回工单 */
    ApprovalRequestDO reject(ApprovalDecisionReqVO reqVO);

    /** 经办人撤销自己未处理的待复核工单 */
    ApprovalRequestDO cancel(ApprovalDecisionReqVO reqVO);

    /** 分页查询（自动按当前用户数据权限过滤） */
    PageResult<ApprovalRequestDO> getPage(ApprovalPageReqVO reqVO);

    /** 工单详情（校验数据权限） */
    ApprovalRequestDO getDetail(Long id);

    /** 当前用户可见的待复核工单数量 */
    long getPendingCount();

    /** 查询全部复核策略 */
    List<ApprovalPolicyDO> listPolicies();

    /** 更新复核策略 */
    void updatePolicy(ApprovalPolicyUpdateReqVO reqVO);
}
