package com.sam.invest.system.service.approval;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.operlog.OperLogWriter;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.system.controller.approval.vo.ApprovalDecisionReqVO;
import com.sam.invest.system.controller.approval.vo.ApprovalPageReqVO;
import com.sam.invest.system.controller.approval.vo.ApprovalPolicyUpdateReqVO;
import com.sam.invest.system.controller.approval.vo.ApprovalSubmitReqVO;
import com.sam.invest.system.dal.dataobject.ApprovalPolicyDO;
import com.sam.invest.system.dal.dataobject.ApprovalRequestDO;
import com.sam.invest.system.dal.dataobject.SysUserDO;
import com.sam.invest.system.dal.mysql.ApprovalPolicyMapper;
import com.sam.invest.system.dal.mysql.ApprovalRequestMapper;
import com.sam.invest.system.dal.mysql.SysUserMapper;
import com.sam.invest.system.enums.ApprovalStatus;
import com.sam.invest.system.enums.ErrorCodeConstants;
import com.sam.invest.system.service.ApprovalService;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.system.service.scope.DataScopeServiceImpl;
import com.sam.invest.system.util.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 轻量级双人复核（Maker-Checker）工作流核心实现。
 */
@Slf4j
@Service
public class ApprovalServiceImpl implements ApprovalService {

    private final ApprovalPolicyMapper policyMapper;
    private final ApprovalRequestMapper requestMapper;
    private final SysUserMapper userMapper;
    private final SerialService serialService;
    private final DataScopeService dataScopeService;
    private final ObjectProvider<OperLogWriter> operLogWriterProvider;
    private final Map<String, ApprovalTaskHandler> handlerMap;

    public ApprovalServiceImpl(ApprovalPolicyMapper policyMapper,
                               ApprovalRequestMapper requestMapper,
                               SysUserMapper userMapper,
                               SerialService serialService,
                               DataScopeService dataScopeService,
                               ObjectProvider<OperLogWriter> operLogWriterProvider,
                               List<ApprovalTaskHandler> handlers) {
        this.policyMapper = policyMapper;
        this.requestMapper = requestMapper;
        this.userMapper = userMapper;
        this.serialService = serialService;
        this.dataScopeService = dataScopeService;
        this.operLogWriterProvider = operLogWriterProvider;
        this.handlerMap = handlers == null ? Map.of() : handlers.stream()
                .collect(Collectors.toMap(ApprovalTaskHandler::actionType, Function.identity(), (a, b) -> a));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ApprovalRequestDO submit(ApprovalSubmitReqVO reqVO) {
        if (!StringUtils.hasText(reqVO.getReason())) {
            throw ErrorCodeConstants.APPROVAL_REASON_REQUIRED.exception();
        }
        ApprovalTaskHandler handler = handlerMap.get(reqVO.getActionType());
        if (handler == null) {
            throw ErrorCodeConstants.APPROVAL_HANDLER_NOT_FOUND.exception();
        }
        SysUserDO maker = requireCurrentUser();
        ApprovalPreparedTask prepared = handler.prepare(reqVO.getPayloadJson(), reqVO.getReason().trim());

        String orgCode = DataScopeServiceImpl.normalizeOrg(prepared.getOrgCode());
        dataScopeService.checkOrg(orgCode);
        if (prepared.getProductType() != null) {
            dataScopeService.checkProductType(prepared.getProductType());
        }
        if (StringUtils.hasText(prepared.getBizKey())) {
            ApprovalRequestDO pending = requestMapper.selectPendingByBizKey(reqVO.getActionType(), prepared.getBizKey());
            if (pending != null) {
                throw ErrorCodeConstants.APPROVAL_PENDING_DUPLICATE.exception();
            }
        }

        ApprovalRequestDO entity = new ApprovalRequestDO();
        String spKey = serialService.dateKey("SP");
        entity.setRequestNo(spKey + serialService.nextFormatted(spKey, 6));
        entity.setActionType(reqVO.getActionType());
        entity.setBizKey(StringUtils.hasText(prepared.getBizKey()) ? prepared.getBizKey() : entity.getRequestNo());
        entity.setBizTitle(StringUtils.hasText(prepared.getBizTitle()) ? prepared.getBizTitle() : reqVO.getActionType());
        entity.setOrgCode(orgCode);
        entity.setProductType(prepared.getProductType());
        entity.setAmountFen(prepared.getAmountFen() != null ? prepared.getAmountFen() : 0L);
        entity.setReason(reqVO.getReason().trim());
        entity.setPayloadJson(StringUtils.hasText(prepared.getNormalizedPayloadJson())
                ? prepared.getNormalizedPayloadJson() : reqVO.getPayloadJson());
        entity.setBeforeValue(prepared.getBeforeValueJson());
        entity.setStatus(ApprovalStatus.PENDING);
        entity.setMakerUserId(maker.getId());
        entity.setMakerUsername(maker.getUsername());
        entity.setCreator(maker.getUsername());
        entity.setUpdater(maker.getUsername());
        requestMapper.insert(entity);

        writeAuditSnapshot(maker, "提交复核:" + reqVO.getActionType(),
                entity.getRequestNo() + " | " + entity.getReason(),
                entity.getBeforeValue(), null, 0);
        return requestMapper.selectById(entity.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ApprovalRequestDO approve(ApprovalDecisionReqVO reqVO) {
        ApprovalRequestDO ticket = requireRequest(reqVO.getId());
        enforceTicketScope(ticket);
        SysUserDO checker = requireCurrentUser();

        if (Objects.equals(ticket.getMakerUserId(), checker.getId())) {
            throw ErrorCodeConstants.APPROVAL_SELF_REVIEW_FORBIDDEN.exception();
        }
        ApprovalTaskHandler handler = handlerMap.get(ticket.getActionType());
        if (handler == null) {
            throw ErrorCodeConstants.APPROVAL_HANDLER_NOT_FOUND.exception();
        }

        LocalDateTime now = LocalDateTime.now();
        int updated = requestMapper.update(null, new LambdaUpdateWrapper<ApprovalRequestDO>()
                .eq(ApprovalRequestDO::getId, ticket.getId())
                .eq(ApprovalRequestDO::getStatus, ApprovalStatus.PENDING)
                .set(ApprovalRequestDO::getStatus, ApprovalStatus.APPROVED)
                .set(ApprovalRequestDO::getCheckerUserId, checker.getId())
                .set(ApprovalRequestDO::getCheckerUsername, checker.getUsername())
                .set(ApprovalRequestDO::getCheckerComment, StringUtils.hasText(reqVO.getComment()) ? reqVO.getComment().trim() : "复核通过")
                .set(ApprovalRequestDO::getCheckedTime, now)
                .set(ApprovalRequestDO::getUpdater, checker.getUsername()));
        if (updated == 0) {
            throw ErrorCodeConstants.APPROVAL_REQUEST_STATUS_INVALID.exception();
        }

        ticket.setCheckerUserId(checker.getId());
        ticket.setCheckerUsername(checker.getUsername());
        ticket.setCheckerComment(reqVO.getComment());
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

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ApprovalRequestDO reject(ApprovalDecisionReqVO reqVO) {
        ApprovalRequestDO ticket = requireRequest(reqVO.getId());
        enforceTicketScope(ticket);
        SysUserDO checker = requireCurrentUser();

        if (Objects.equals(ticket.getMakerUserId(), checker.getId())) {
            throw ErrorCodeConstants.APPROVAL_SELF_REVIEW_FORBIDDEN.exception();
        }
        String comment = StringUtils.hasText(reqVO.getComment()) ? reqVO.getComment().trim() : "复核驳回";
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

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ApprovalRequestDO cancel(ApprovalDecisionReqVO reqVO) {
        ApprovalRequestDO ticket = requireRequest(reqVO.getId());
        SysUserDO maker = requireCurrentUser();
        if (!Objects.equals(ticket.getMakerUserId(), maker.getId())) {
            throw new ServiceException(ErrorCodeConstants.DATA_SCOPE_FORBIDDEN.getCode(), "仅提交人本人可撤销待复核工单");
        }
        String comment = StringUtils.hasText(reqVO.getComment()) ? reqVO.getComment().trim() : "经办人主动撤回";
        int updated = requestMapper.update(null, new LambdaUpdateWrapper<ApprovalRequestDO>()
                .eq(ApprovalRequestDO::getId, ticket.getId())
                .eq(ApprovalRequestDO::getStatus, ApprovalStatus.PENDING)
                .set(ApprovalRequestDO::getStatus, ApprovalStatus.CANCELLED)
                .set(ApprovalRequestDO::getCheckerComment, comment)
                .set(ApprovalRequestDO::getUpdater, maker.getUsername()));
        if (updated == 0) {
            throw ErrorCodeConstants.APPROVAL_REQUEST_STATUS_INVALID.exception();
        }
        return requestMapper.selectById(ticket.getId());
    }

    @Override
    public PageResult<ApprovalRequestDO> getPage(ApprovalPageReqVO reqVO) {
        LambdaQueryWrapper<ApprovalRequestDO> qw = buildScopedQuery(reqVO);
        qw.orderByDesc(ApprovalRequestDO::getId);
        Page<ApprovalRequestDO> page = requestMapper.selectPage(new Page<>(reqVO.getPageNo(), reqVO.getPageSize()), qw);
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    public ApprovalRequestDO getDetail(Long id) {
        ApprovalRequestDO ticket = requireRequest(id);
        enforceTicketScope(ticket);
        return ticket;
    }

    @Override
    public long getPendingCount() {
        ApprovalPageReqVO req = new ApprovalPageReqVO();
        req.setStatus(ApprovalStatus.PENDING);
        Long count = requestMapper.selectCount(buildScopedQuery(req));
        return count != null ? count : 0L;
    }

    @Override
    public List<ApprovalPolicyDO> listPolicies() {
        return policyMapper.selectList(new LambdaQueryWrapper<ApprovalPolicyDO>()
                .orderByAsc(ApprovalPolicyDO::getId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updatePolicy(ApprovalPolicyUpdateReqVO reqVO) {
        ApprovalPolicyDO policy = policyMapper.selectById(reqVO.getId());
        if (policy == null) {
            throw ErrorCodeConstants.APPROVAL_POLICY_NOT_EXISTS.exception();
        }
        SysUserDO user = requireCurrentUser();
        String beforeJson = String.format(
                "{\"dualControl\":%d,\"strictDirectBlock\":%d,\"amountThreshold\":%d}",
                policy.getDualControl(), policy.getStrictDirectBlock(), policy.getAmountThreshold());
        String afterJson = String.format(
                "{\"dualControl\":%d,\"strictDirectBlock\":%d,\"amountThreshold\":%d}",
                reqVO.getDualControl(), reqVO.getStrictDirectBlock(), reqVO.getAmountThreshold());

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

    private LambdaQueryWrapper<ApprovalRequestDO> buildScopedQuery(ApprovalPageReqVO reqVO) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        LambdaQueryWrapper<ApprovalRequestDO> qw = new LambdaQueryWrapper<ApprovalRequestDO>()
                .eq(StringUtils.hasText(reqVO.getActionType()), ApprovalRequestDO::getActionType, reqVO.getActionType())
                .eq(StringUtils.hasText(reqVO.getStatus()), ApprovalRequestDO::getStatus, reqVO.getStatus())
                .eq(StringUtils.hasText(reqVO.getOrgCode()), ApprovalRequestDO::getOrgCode, reqVO.getOrgCode())
                .and(StringUtils.hasText(reqVO.getKeyword()), w -> w
                        .like(ApprovalRequestDO::getRequestNo, reqVO.getKeyword())
                        .or().like(ApprovalRequestDO::getBizTitle, reqVO.getKeyword())
                        .or().like(ApprovalRequestDO::getMakerUsername, reqVO.getKeyword()));
        if (!scope.isAllOrg()) {
            qw.eq(ApprovalRequestDO::getOrgCode, scope.getOrgCode());
        }
        if (scope.isSelfOnly() && scope.getUserId() != null) {
            qw.eq(ApprovalRequestDO::getMakerUserId, scope.getUserId());
        }
        if (scope.isProductTypeRestricted()) {
            qw.and(w -> w.isNull(ApprovalRequestDO::getProductType)
                    .or().in(ApprovalRequestDO::getProductType, scope.getAllowedProductTypes()));
        }
        return qw;
    }

    private void enforceTicketScope(ApprovalRequestDO ticket) {
        dataScopeService.checkOrg(ticket.getOrgCode());
        if (ticket.getProductType() != null) {
            dataScopeService.checkProductType(ticket.getProductType());
        }
    }

    private ApprovalRequestDO requireRequest(Long id) {
        ApprovalRequestDO ticket = requestMapper.selectById(id);
        if (ticket == null) {
            throw ErrorCodeConstants.APPROVAL_REQUEST_NOT_EXISTS.exception();
        }
        return ticket;
    }

    private SysUserDO requireCurrentUser() {
        Long userId = SecurityUtils.getLoginUserId();
        SysUserDO user = userMapper.selectById(userId);
        if (user == null) {
            throw ErrorCodeConstants.USER_NOT_EXISTS.exception();
        }
        return user;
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

    private String truncate(String s, int max) {
        return s != null && s.length() > max ? s.substring(0, max) : s;
    }
}
