package com.sam.invest.settlement.service.gateway;

import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.customer.dal.mysql.CustomerMapper;
import com.sam.invest.settlement.dal.dataobject.BankGatewayChannelDO;
import com.sam.invest.settlement.dal.mysql.BankCardVerifyLogMapper;
import com.sam.invest.settlement.dal.mysql.BankGatewayChannelMapper;
import com.sam.invest.settlement.dal.mysql.BankGatewayTxnMapper;
import com.sam.invest.settlement.gateway.SamGatewayProperties;
import com.sam.invest.settlement.service.BankReconcileService;
import com.sam.invest.settlement.service.manager.BankGatewayManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BankGatewayWebhookSecurityTest {

    @SuppressWarnings("unchecked")
    @Test
    void webhookRejectsMissingNonceToPreventReplayBypass() {
        BankGatewayChannelMapper channelMapper = mock(BankGatewayChannelMapper.class);
        BankGatewayTxnMapper txnMapper = mock(BankGatewayTxnMapper.class);
        BankCardVerifyLogMapper verifyLogMapper = mock(BankCardVerifyLogMapper.class);
        CustomerMapper customerMapper = mock(CustomerMapper.class);
        SerialService serialService = mock(SerialService.class);
        SamGatewayProperties props = new SamGatewayProperties();
        ObjectProvider<BankReconcileService> reconcileProvider = mock(ObjectProvider.class);
        ObjectProvider<StringRedisTemplate> redisProvider = mock(ObjectProvider.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        BankGatewayManager manager = mock(BankGatewayManager.class);

        BankGatewayChannelDO ch = new BankGatewayChannelDO();
        ch.setChannelCode("cmb-direct");
        ch.setProviderType("HTTP_REST");
        ch.setEnabled(1);
        when(channelMapper.selectByChannelCode("cmb-direct")).thenReturn(ch);

        BankGatewayServiceImpl svc = new BankGatewayServiceImpl(
                channelMapper, txnMapper, verifyLogMapper, customerMapper, serialService,
                props, List.of(), JsonMapper.builder().build(), reconcileProvider, redisProvider, publisher, manager);

        String ts = String.valueOf(Instant.now().getEpochSecond());
        ServiceException ex = assertThrows(ServiceException.class, () ->
                svc.handleWebhookCallback("cmb-direct", ts, "sha256=abc", "   ", "{\"gatewayTxnNo\":\"GW1\"}"));
        assertEquals(401, ex.getCode());
        verify(manager, never()).applyTerminalOutcomeAtomically(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }
}
