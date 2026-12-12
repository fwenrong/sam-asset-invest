package com.sam.invest.system.service.manager;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.sam.invest.common.operlog.OperLogWriter;
import com.sam.invest.system.controller.approval.vo.ApprovalPolicyUpdateReqVO;
import com.sam.invest.system.dal.dataobject.ApprovalPolicyDO;
import com.sam.invest.system.dal.dataobject.ApprovalRequestDO;
import com.sam.invest.system.dal.dataobject.SysUserDO;
import com.sam.invest.system.dal.mysql.ApprovalPolicyMapper;
import com.sam.invest.system.dal.mysql.ApprovalRequestMapper;
import com.sam.invest.system.enums.ApprovalStatus;
import com.sam.invest.system.enums.ErrorCodeConstants;
import com.sam.invest.system.service.approval.ApprovalExecutionContext;
import com.sam.invest.system.service.approval.ApprovalExecutionResult;
import com.sam.invest.system.service.approval.ApprovalTaskHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

/**
 * 双人复核（Maker-Checker）原子事务 Manager：仅承载受保护的状态推进、执行回调与快照落库。
 */
@Component
@RequiredArgsConstructor
public class ApprovalManager {

    private final ApprovalPolicyMapper policyMapper;
    private final ApprovalRequestMapper requestMapper;
    private final ObjectProvider<OperLogWriter> operLogWriterProvider;

    @Transactional(rollbackFor = Exception.class)
    public ApprovalRequestDO insertRequestAndAudit(ApprovalRequestDO entity, SysUserDO maker, String auditOperation) {
        requestMapper.insert(entity);
        writeAuditSnapshot(maker, auditOperation,
                entity.getRequestNo() + " | " + entity.getReason(),
                entity.getBeforeValue(), null, 0);
        return requestMapper.selectById(entity.getId());
    }

    @Transactional(rollbackFor = Exception.class)
    public ApprovalRequestDO approveAndExecuteAtomically(ApprovalRequestDO ticket, SysUserDO checker,
                                                         String comment, ApprovalTaskHandler handler) {
        LocalDateTime now = LocalDateTime.now();
        int updated = requestMapper.update(null, new LambdaUpdateWrapper<ApprovalRequestDO>()
                .eq(ApprovalRequestDO::getId, ticket.getId())
                .eq(ApprovalRequestDO::getStatus, ApprovalStatus.PENDING)
                .set(ApprovalRequestDO::getStatus, ApprovalStatus.APPROVED)
                .set(ApprovalRequestDO::getCheckerUserId, checker.getId())
                .set(ApprovalRequestDO::getCheckerUsername, checker.getUsername())
                .set(ApprovalRequestDO::getCheckerComment, comment)
                .set(ApprovalRequestDO::getCheckedTime, now)
                .set(ApprovalRequestDO::getUpdater, checker.getUsername()));
        if (updated == 0) {
            throw ErrorCodeConstants.APPROVAL_REQUEST_STATUS_INVALID.exception();
        }

        ticket.setCheckerUserId(checker.getId());
        ticket.setCheckerUsername(checker.getUsername());
        ticket.setCheckerComment(comment);
        ticket.setCheckedTime(now);

        ApprovalExecutionResult result = ApprovalExecutionContext.runApproved(
                ticket.getId(), () -> handler.execute(ticket));

        String beforeVal = result != null && StringUtils.hasText(result.getBeforeValueJson())
                ? result.getBeforeValueJson() : ticket.getBeforeValue();
        String afterVal = result != null ? result.getAfterValueJson() : null;
        String summary = result != null ? result.getExecResultSummary() : "已执行";

        requestMapper.update(null, new LambdaUpdateWrapper<ApprovalRequestDO>()
                .eq(ApprovalRequestDO::getId, ticket.getId())
                .set(ApprovalRequestDO::getBeforeValue, beforeVal)
                .set(ApprovalRequestDO::getAfterValue, afterVal)
                .set(ApprovalRequestDO::getExecResult, truncate(summary, 950)));

        writeAuditSnapshot(checker, "复核通过:" + ticket.getActionType(),
                ticket.getRequestNo() + " | maker=" + ticket.getMakerUsername() + " | reason=" + ticket.getReason(),
                beforeVal, afterVal, 0);
        return requestMapper.selectById(ticket.getId());
    }

    @Transactional(rollbackFor = Exception.class)
    public ApprovalRequestDO rejectRequestAndAudit(ApprovalRequestDO ticket, SysUserDO checker, String comment) {
        LocalDateTime now = LocalDateTime.now();
        int updated = requestMapper.update(null, new LambdaUpdateWrapper<ApprovalRequestDO>()
                .eq(ApprovalRequestDO::getId, ticket.getId())
                .eq(ApprovalRequestDO::getStatus, ApprovalStatus.PENDING)
                .set(ApprovalRequestDO::getStatus, ApprovalStatus.REJECTED)
                .set(ApprovalRequestDO::getCheckerUserId, checker.getId())
                .set(ApprovalRequestDO::getCheckerUsername, checker.getUsername())
                .set(ApprovalRequestDO::getCheckerComment, comment)
                .set(ApprovalRequestDO::getCheckedTime, now)
                .set(ApprovalRequestDO::getUpdater, checker.getUsername()));
        if (updated == 0) {
            throw ErrorCodeConstants.APPROVAL_REQUEST_STATUS_INVALID.exception();
        }
        writeAuditSnapshot(checker, "复核驳回:" + ticket.getActionType(),
                ticket.getRequestNo() + " | comment=" + comment,
                ticket.getBeforeValue(), null, 0);
        return requestMapper.selectById(ticket.getId());
    }

    @Transactional(rollbackFor = Exception.class)
    public ApprovalRequestDO cancelRequestAtomically(Long id, String makerUsername, String comment) {
        int updated = requestMapper.update(null, new LambdaUpdateWrapper<ApprovalRequestDO>()
                .eq(ApprovalRequestDO::getId, id)
                .eq(ApprovalRequestDO::getStatus, ApprovalStatus.PENDING)
                .set(ApprovalRequestDO::getStatus, ApprovalStatus.CANCELLED)
                .set(ApprovalRequestDO::getCheckerComment, comment)
                .set(ApprovalRequestDO::getUpdater, makerUsername));
        if (updated == 0) {
            throw ErrorCodeConstants.APPROVAL_REQUEST_STATUS_INVALID.exception();
        }
        return requestMapper.selectById(id);
    }

    @Transactional(rollbackFor = Exception.class)
    public void updatePolicyAndAudit(ApprovalPolicyDO policy, ApprovalPolicyUpdateReqVO reqVO,
                                     SysUserDO user, String beforeJson, String afterJson) {
        policyMapper.update(null, new LambdaUpdateWrapper<ApprovalPolicyDO>()
                .eq(ApprovalPolicyDO::getId, reqVO.getId())
                .set(ApprovalPolicyDO::getDualControl, reqVO.getDualControl())
                .set(ApprovalPolicyDO::getStrictDirectBlock, reqVO.getStrictDirectBlock())
                .set(ApprovalPolicyDO::getAmountThreshold, reqVO.getAmountThreshold())
                .set(reqVO.getRemark() != null, ApprovalPolicyDO::getRemark, reqVO.getRemark())
                .set(ApprovalPolicyDO::getUpdater, user.getUsername()));

        writeAuditSnapshot(user, "修改复核策略:" + policy.getActionType(),
                policy.getActionName(), beforeJson, afterJson, 0);
    }

    private void writeAuditSnapshot(SysUserDO user, String operation, String params,
                                    String beforeVal, String afterVal, int resultCode) {
        OperLogWriter writer = operLogWriterProvider.getIfAvailable();
        if (writer != null) {
            writer.writeSnapshot(user.getId(), user.getUsername(), "双人复核",
                    operation, "ApprovalServiceImpl", truncate(params, 1800),
                    beforeVal, afterVal, resultCode);
        }
    }

    private static String truncate(String s, int max) {
        return s != null && s.length() > max ? s.substring(0, max) : s;
    }
}
