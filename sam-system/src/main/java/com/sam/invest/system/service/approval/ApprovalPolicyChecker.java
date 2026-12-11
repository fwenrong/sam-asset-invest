package com.sam.invest.system.service.approval;

import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.system.dal.dataobject.ApprovalPolicyDO;
import com.sam.invest.system.dal.mysql.ApprovalPolicyMapper;
import com.sam.invest.system.enums.ErrorCodeConstants;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 双人复核策略守卫：在直连业务入口校验是否必须先通过 Maker-Checker 工单。
 */
@Component
@RequiredArgsConstructor
public class ApprovalPolicyChecker {

    private final ApprovalPolicyMapper policyMapper;

    @Value("${sam.approval.strict-direct-block:false}")
    private boolean globalStrictDirectBlock;

    /**
     * 校验直连写操作是否被策略拦截；当处于 Checker 审批回调上下文 {@link ApprovalExecutionContext} 时直接放行。
     */
    public void checkDirectAllowed(String actionType, Long amountFen, String customMsg) {
        if (ApprovalExecutionContext.isApprovedExecution()) {
            return;
        }
        ApprovalPolicyDO policy = policyMapper.selectByActionType(actionType);
        if (policy == null || !Integer.valueOf(1).equals(policy.getDualControl())) {
            return;
        }
        boolean strict = globalStrictDirectBlock || Integer.valueOf(1).equals(policy.getStrictDirectBlock());
        long threshold = policy.getAmountThreshold() != null ? policy.getAmountThreshold() : 0L;
        boolean overThreshold = threshold > 0 && amountFen != null && amountFen >= threshold;
        if (strict || overThreshold) {
            String msg = customMsg != null ? customMsg : ErrorCodeConstants.APPROVAL_REQUIRED_DIRECT_BLOCKED.getMsg();
            throw new ServiceException(ErrorCodeConstants.APPROVAL_REQUIRED_DIRECT_BLOCKED.getCode(), msg);
        }
    }
}
