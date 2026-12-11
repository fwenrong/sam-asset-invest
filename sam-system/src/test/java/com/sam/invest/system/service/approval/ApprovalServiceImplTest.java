package com.sam.invest.system.service.approval;

import cn.dev33.satoken.stp.StpUtil;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.operlog.OperLogWriter;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.system.controller.approval.vo.ApprovalDecisionReqVO;
import com.sam.invest.system.dal.dataobject.ApprovalRequestDO;
import com.sam.invest.system.dal.dataobject.SysUserDO;
import com.sam.invest.system.dal.mysql.ApprovalPolicyMapper;
import com.sam.invest.system.dal.mysql.ApprovalRequestMapper;
import com.sam.invest.system.dal.mysql.SysUserMapper;
import com.sam.invest.system.enums.ApprovalActionType;
import com.sam.invest.system.enums.ApprovalStatus;
import com.sam.invest.system.enums.ErrorCodeConstants;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.util.SecurityUtils;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ApprovalServiceImplTest {

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), ApprovalRequestDO.class);
    }

    @SuppressWarnings("unchecked")
    @Test
    void makerCannotSelfApproveAndDifferentCheckerSucceeds() {
        ApprovalPolicyMapper policyMapper = mock(ApprovalPolicyMapper.class);
        ApprovalRequestMapper requestMapper = mock(ApprovalRequestMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SerialService serialService = mock(SerialService.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);
        ObjectProvider<OperLogWriter> operLogProvider = mock(ObjectProvider.class);
        OperLogWriter operLogWriter = mock(OperLogWriter.class);
        when(operLogProvider.getIfAvailable()).thenReturn(operLogWriter);

        ApprovalTaskHandler handler = new ApprovalTaskHandler() {
            @Override
            public String actionType() {
                return ApprovalActionType.NAV_CORRECTION;
            }

            @Override
            public ApprovalPreparedTask prepare(String payloadJson, String reason) {
                return ApprovalPreparedTask.builder().bizKey("K").bizTitle("T").orgCode("HQ").build();
            }

            @Override
            public ApprovalExecutionResult execute(ApprovalRequestDO request) {
                return ApprovalExecutionResult.builder()
                        .beforeValueJson("{\"nav\":1.25}")
                        .afterValueJson("{\"nav\":1.50}")
                        .execResultSummary("ok")
                        .build();
            }
        };

        ApprovalServiceImpl service = new ApprovalServiceImpl(
                policyMapper, requestMapper, userMapper, serialService, dataScopeService, operLogProvider, List.of(handler));

        ApprovalRequestDO ticket = new ApprovalRequestDO();
        ticket.setId(10L);
        ticket.setRequestNo("SP261211000001");
        ticket.setActionType(ApprovalActionType.NAV_CORRECTION);
        ticket.setOrgCode("HQ");
        ticket.setReason("test correction");
        ticket.setStatus(ApprovalStatus.PENDING);
        ticket.setMakerUserId(1L);
        ticket.setMakerUsername("maker1");
        when(requestMapper.selectById(10L)).thenReturn(ticket);

        SysUserDO maker = new SysUserDO();
        maker.setId(1L);
        maker.setUsername("maker1");
        SysUserDO checker = new SysUserDO();
        checker.setId(2L);
        checker.setUsername("checker2");
        when(userMapper.selectById(1L)).thenReturn(maker);
        when(userMapper.selectById(2L)).thenReturn(checker);

        ApprovalDecisionReqVO req = new ApprovalDecisionReqVO();
        req.setId(10L);
        req.setComment("approve");

        try (MockedStatic<SecurityUtils> sec = org.mockito.Mockito.mockStatic(SecurityUtils.class);
             MockedStatic<StpUtil> stp = org.mockito.Mockito.mockStatic(StpUtil.class)) {
            sec.when(SecurityUtils::getLoginUserId).thenReturn(1L);
            ServiceException ex = assertThrows(ServiceException.class, () -> service.approve(req));
            assertEquals(ErrorCodeConstants.APPROVAL_SELF_REVIEW_FORBIDDEN.getCode(), ex.getCode());

            sec.when(SecurityUtils::getLoginUserId).thenReturn(2L);
            when(requestMapper.update(any(), any())).thenReturn(1);
            ApprovalRequestDO approved = service.approve(req);
            assertEquals("SP261211000001", approved.getRequestNo());
            verify(operLogWriter).writeSnapshot(any(), any(), any(), any(), any(), any(), any(), any(), anyInt());
        }
    }
}
