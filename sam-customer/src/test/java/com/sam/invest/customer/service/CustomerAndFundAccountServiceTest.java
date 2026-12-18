package com.sam.invest.customer.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.customer.controller.vo.BankCardVerifyReqVO;
import com.sam.invest.customer.controller.vo.BankCardVerifyRespVO;
import com.sam.invest.customer.controller.vo.CustomerRespVO;
import com.sam.invest.customer.controller.vo.CustomerSaveReqVO;
import com.sam.invest.customer.controller.vo.FundAccountAdjustReqVO;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.dal.dataobject.CustomerFundAccountDO;
import com.sam.invest.customer.dal.mysql.CustomerFundAccountMapper;
import com.sam.invest.customer.dal.mysql.CustomerFundTxnMapper;
import com.sam.invest.customer.dal.mysql.CustomerMapper;
import com.sam.invest.customer.enums.ErrorCodeConstants;
import com.sam.invest.customer.port.BankCardVerifyPort;
import com.sam.invest.customer.port.CustomerFundGatewayPort;
import com.sam.invest.customer.service.manager.CustomerManager;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.approval.ApprovalPolicyChecker;
import com.sam.invest.system.service.scope.DataScopeInfo;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import org.mockito.InOrder;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CustomerAndFundAccountServiceTest {

    @BeforeAll
    static void initMybatisPlusCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, CustomerDO.class);
        TableInfoHelper.initTableInfo(assistant, CustomerFundAccountDO.class);
    }

    @Test
    void createCustomerPropagatesBookCodeAndRejectsDuplicateCert() {
        CustomerMapper customerMapper = mock(CustomerMapper.class);
        CustomerFundAccountMapper accountMapper = mock(CustomerFundAccountMapper.class);
        SerialService serialService = mock(SerialService.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);
        ApprovalPolicyChecker approvalChecker = mock(ApprovalPolicyChecker.class);
        CustomerManager customerManager = mock(CustomerManager.class);

        when(serialService.dateKey(anyString())).thenAnswer(inv -> inv.getArgument(0) + "261218");
        when(serialService.nextFormatted(anyString(), anyInt())).thenReturn("00000001");
        when(dataScopeService.resolveOrgForWrite(any())).thenReturn("SH_CORP");
        when(dataScopeService.getCurrentUserScope()).thenReturn(DataScopeInfo.builder()
                .userId(8L).username("sh_ops").orgCode("SH_CORP").bookCode("BOOK-SH").dataScope("ORG").build());
        when(dataScopeService.resolveBookForWrite(null, "SH_CORP")).thenReturn("BOOK-SH");
        when(customerManager.createCustomerAtomically(any(), any())).thenReturn(88L);

        CustomerServiceImpl svc = new CustomerServiceImpl(
                customerMapper, accountMapper, serialService, dataScopeService, approvalChecker, customerManager);

        CustomerSaveReqVO req = new CustomerSaveReqVO();
        req.setName("上海测试客户");
        req.setType(0);
        req.setCertType(0);
        req.setCertNo("310101199001019999");
        CustomerSaveReqVO.BankAccount bank = new CustomerSaveReqVO.BankAccount();
        bank.setBankName("招行上海");
        bank.setBankAccountNo("6225880100001234");
        req.setBankAccount(bank);

        Long id = svc.createCustomer(req);
        assertEquals(88L, id);

        ArgumentCaptor<CustomerFundAccountDO> accCap = ArgumentCaptor.forClass(CustomerFundAccountDO.class);
        verify(customerManager).createCustomerAtomically(any(CustomerDO.class), accCap.capture());
        assertEquals("BOOK-SH", accCap.getValue().getBookCode());

        CustomerDO dup = new CustomerDO();
        dup.setId(99L);
        when(customerMapper.selectByCertNo(0, "310101199001019999")).thenReturn(dup);
        ServiceException ex = assertThrows(ServiceException.class, () -> svc.createCustomer(req));
        assertEquals(ErrorCodeConstants.CUSTOMER_CERT_DUPLICATE.getCode(), ex.getCode());
    }

    @Test
    void getCustomerDetailIncludesBookCodeAndBalanceBreakdown() {
        CustomerMapper customerMapper = mock(CustomerMapper.class);
        CustomerFundAccountMapper accountMapper = mock(CustomerFundAccountMapper.class);
        SerialService serialService = mock(SerialService.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);
        ApprovalPolicyChecker approvalChecker = mock(ApprovalPolicyChecker.class);
        CustomerManager customerManager = mock(CustomerManager.class);

        CustomerDO cust = new CustomerDO();
        cust.setId(10L);
        cust.setCustomerNo("C26121800000010");
        cust.setName("客户A");
        cust.setOrgCode("SH_CORP");
        cust.setOwnerUserId(1L);
        when(customerMapper.selectById(10L)).thenReturn(cust);

        CustomerFundAccountDO acc = new CustomerFundAccountDO();
        acc.setId(100L);
        acc.setCustomerId(10L);
        acc.setAccountNo("FA26121800000100");
        acc.setBalance(500_000L);
        acc.setFrozenBalance(120_000L);
        acc.setBookCode("BOOK-SH");
        when(accountMapper.selectListByCustomerId(10L)).thenReturn(List.of(acc));

        CustomerServiceImpl svc = new CustomerServiceImpl(
                customerMapper, accountMapper, serialService, dataScopeService, approvalChecker, customerManager);
        CustomerRespVO detail = svc.getCustomerDetail(10L);

        assertEquals(500_000L, detail.getTotalBalance());
        assertEquals(120_000L, detail.getTotalFrozenBalance());
        assertEquals(380_000L, detail.getTotalAvailableBalance());
        assertEquals("BOOK-SH", detail.getFundAccounts().get(0).getBookCode());
    }

    @SuppressWarnings("unchecked")
    @Test
    void withdrawValidatesAvailableBalanceRequiresVerifyForExternalChannelAndSupportsIdempotency() {
        CustomerFundAccountMapper accountMapper = mock(CustomerFundAccountMapper.class);
        CustomerFundTxnMapper txnMapper = mock(CustomerFundTxnMapper.class);
        CustomerMapper customerMapper = mock(CustomerMapper.class);
        SerialService serialService = mock(SerialService.class);
        ObjectProvider<BankCardVerifyPort> verifyProvider = mock(ObjectProvider.class);
        ObjectProvider<CustomerFundGatewayPort> gatewayProvider = mock(ObjectProvider.class);
        CustomerManager customerManager = mock(CustomerManager.class);

        when(serialService.dateKey(anyString())).thenReturn("FT261218");
        when(serialService.nextFormatted(anyString(), anyInt())).thenReturn("00000001");

        CustomerFundAccountDO acc = new CustomerFundAccountDO();
        acc.setId(5L);
        acc.setCustomerId(10L);
        acc.setAccountNo("FA005");
        acc.setStatus(0);
        acc.setVerifyStatus(0);
        acc.setBalance(100_000L);
        acc.setFrozenBalance(40_000L); // available = 60,000
        when(accountMapper.selectById(5L)).thenReturn(acc);

        CustomerFundAccountServiceImpl svc = new CustomerFundAccountServiceImpl(
                accountMapper, txnMapper, customerMapper, serialService, verifyProvider, gatewayProvider,
                mock(DataScopeService.class), customerManager);

        // 1. Available balance insufficient (70,000 > 60,000)
        FundAccountAdjustReqVO overReq = new FundAccountAdjustReqVO();
        overReq.setAccountId(5L);
        overReq.setAmount(70_000L);
        ServiceException overEx = assertThrows(ServiceException.class, () -> svc.withdrawWithGateway(overReq));
        assertEquals(ErrorCodeConstants.FUND_ACCOUNT_BALANCE_INSUFFICIENT.getCode(), overEx.getCode());

        // 2. Non-mock gateway rejected when unverified (verifyStatus = 0)
        FundAccountAdjustReqVO extReq = new FundAccountAdjustReqVO();
        extReq.setAccountId(5L);
        extReq.setAmount(20_000L);
        extReq.setChannelCode("cmb-direct");
        assertThrows(ServiceException.class, () -> svc.withdrawWithGateway(extReq));

        // 3. Verified + Idempotent replay avoids duplicate debit
        acc.setVerifyStatus(1);
        CustomerFundGatewayPort gwPort = mock(CustomerFundGatewayPort.class);
        when(gatewayProvider.getIfAvailable()).thenReturn(gwPort);
        CustomerFundGatewayPort.CapitalTransferResult replayRes =
                new CustomerFundGatewayPort.CapitalTransferResult(
                        true, true, true, "cmb-direct", "GW2612180001", "CMB-99", "idempotent hit");
        when(gwPort.findByClientReqId("req-wd-1", "CUSTOMER_WITHDRAW", 5L, 20_000L)).thenReturn(replayRes);

        FundAccountAdjustReqVO replayReq = new FundAccountAdjustReqVO();
        replayReq.setAccountId(5L);
        replayReq.setAmount(20_000L);
        replayReq.setChannelCode("cmb-direct");
        replayReq.setClientReqId("req-wd-1");
        Map<String, Object> out = svc.withdrawWithGateway(replayReq);
        assertEquals("PROCESSING", out.get("status"));
        assertTrue((Boolean) out.get("idempotent"));
        verify(customerManager, never()).applyWithdrawOutcomeAtomically(
                anyLong(), anyLong(), anyBoolean(), any(), any(), any(), any(), any());
    }

    @SuppressWarnings("unchecked")
    @Test
    void fourFactorVerifyPersistsOutcomeViaManager() {
        CustomerFundAccountMapper accountMapper = mock(CustomerFundAccountMapper.class);
        CustomerFundTxnMapper txnMapper = mock(CustomerFundTxnMapper.class);
        CustomerMapper customerMapper = mock(CustomerMapper.class);
        SerialService serialService = mock(SerialService.class);
        ObjectProvider<BankCardVerifyPort> verifyProvider = mock(ObjectProvider.class);
        ObjectProvider<CustomerFundGatewayPort> gatewayProvider = mock(ObjectProvider.class);
        CustomerManager customerManager = mock(CustomerManager.class);

        CustomerFundAccountDO acc = new CustomerFundAccountDO();
        acc.setId(7L);
        acc.setCustomerId(11L);
        acc.setStatus(0);
        acc.setBankAccountName("李四");
        acc.setBankName("工商银行");
        acc.setBankAccountNo("6222020000123456");
        when(accountMapper.selectById(7L)).thenReturn(acc);

        CustomerDO cust = new CustomerDO();
        cust.setId(11L);
        cust.setCertType(0);
        cust.setCertNo("310101199101011234");
        cust.setMobile("13900001111");
        when(customerMapper.selectById(11L)).thenReturn(cust);

        BankCardVerifyPort port = mock(BankCardVerifyPort.class);
        when(verifyProvider.getIfAvailable()).thenReturn(port);
        when(port.verifyFourFactor(any())).thenReturn(
                new BankCardVerifyPort.VerifyResult(true, "unionpay-verify4", "TRACE-99", null, "YZ2612180001"));

        CustomerFundAccountServiceImpl svc = new CustomerFundAccountServiceImpl(
                accountMapper, txnMapper, customerMapper, serialService, verifyProvider, gatewayProvider,
                mock(DataScopeService.class), customerManager);

        BankCardVerifyReqVO req = new BankCardVerifyReqVO();
        req.setAccountId(7L);
        req.setChannelCode("unionpay-verify4");
        BankCardVerifyRespVO resp = svc.verifyFourFactor(req);

        assertNotNull(resp);
        assertEquals(1, resp.getVerifyStatus());
        assertEquals("YZ2612180001", resp.getVerifyNo());
        assertTrue(resp.isPassed());
        verify(customerManager).updateVerifyResultAtomically(eq(7L), eq(1), anyString(), eq("unionpay-verify4"), any(), anyString());
    }

    @Test
    void customerFreezeAndUnfreezeCascadeToFundAccountsAndGuardIndividualUnfreeze() {
        CustomerMapper customerMapper = mock(CustomerMapper.class);
        CustomerFundAccountMapper accountMapper = mock(CustomerFundAccountMapper.class);
        CustomerFundTxnMapper txnMapper = mock(CustomerFundTxnMapper.class);
        CustomerManager realManager = new CustomerManager(customerMapper, accountMapper, txnMapper);

        // 1. Freeze then unfreeze customer must update both customer and fund accounts both times
        realManager.updateStatusAtomically(10L, 1, "admin");
        realManager.updateStatusAtomically(10L, 0, "admin");
        verify(customerMapper, times(2)).update(eq(null), any());
        verify(accountMapper, times(2)).update(eq(null), any());

        // 2. Individual fund account unfreeze blocked while customer is frozen, allowed once customer is active
        SerialService serialService = mock(SerialService.class);
        ObjectProvider<BankCardVerifyPort> verifyProvider = mock(ObjectProvider.class);
        ObjectProvider<CustomerFundGatewayPort> gatewayProvider = mock(ObjectProvider.class);
        CustomerManager mockManager = mock(CustomerManager.class);

        CustomerFundAccountDO acc = new CustomerFundAccountDO();
        acc.setId(55L);
        acc.setCustomerId(10L);
        acc.setStatus(1);
        when(accountMapper.selectById(55L)).thenReturn(acc);

        CustomerDO frozenCust = new CustomerDO();
        frozenCust.setId(10L);
        frozenCust.setStatus(1);
        when(customerMapper.selectById(10L)).thenReturn(frozenCust);

        CustomerFundAccountServiceImpl svc = new CustomerFundAccountServiceImpl(
                accountMapper, txnMapper, customerMapper, serialService, verifyProvider, gatewayProvider,
                mock(DataScopeService.class), mockManager);

        ServiceException blocked = assertThrows(ServiceException.class, () -> svc.updateAccountStatus(55L, 0));
        assertEquals(ErrorCodeConstants.CUSTOMER_FROZEN.getCode(), blocked.getCode());
        verify(mockManager, never()).updateFundAccountStatusAtomically(anyLong(), anyInt(), anyString());

        frozenCust.setStatus(0);
        svc.updateAccountStatus(55L, 0);
        verify(mockManager).updateFundAccountStatusAtomically(eq(55L), eq(0), anyString());

        // 3. updateCustomerAtomically uses targeted column update instead of updateById
        CustomerDO profile = new CustomerDO();
        profile.setId(10L);
        profile.setName("改名客户");
        profile.setStatus(0);
        realManager.updateCustomerAtomically(profile, null);
        verify(customerMapper, never()).updateById(any(CustomerDO.class));
        verify(customerMapper, times(3)).update(eq(null), any());
    }

    @SuppressWarnings("unchecked")
    @Test
    void withdrawReservesBalanceBeforeGatewayCallAndBlocksUnverifiedAutoRoutedChannel() {
        CustomerFundAccountMapper accountMapper = mock(CustomerFundAccountMapper.class);
        CustomerFundTxnMapper txnMapper = mock(CustomerFundTxnMapper.class);
        CustomerMapper customerMapper = mock(CustomerMapper.class);
        SerialService serialService = mock(SerialService.class);
        ObjectProvider<BankCardVerifyPort> verifyProvider = mock(ObjectProvider.class);
        ObjectProvider<CustomerFundGatewayPort> gatewayProvider = mock(ObjectProvider.class);
        CustomerManager customerManager = mock(CustomerManager.class);

        when(serialService.dateKey(anyString())).thenReturn("FT261219");
        when(serialService.nextFormatted(anyString(), anyInt())).thenReturn("00000001", "00000002");

        CustomerFundAccountDO acc = new CustomerFundAccountDO();
        acc.setId(8L);
        acc.setCustomerId(10L);
        acc.setAccountNo("FA008");
        acc.setStatus(0);
        acc.setVerifyStatus(0);
        acc.setBalance(100_000L);
        acc.setFrozenBalance(0L);
        when(accountMapper.selectById(8L)).thenReturn(acc);

        CustomerFundGatewayPort gwPort = mock(CustomerFundGatewayPort.class);
        when(gatewayProvider.getIfAvailable()).thenReturn(gwPort);
        when(gwPort.requiresVerifiedCardForWithdraw(null, null)).thenReturn(true);

        CustomerFundAccountServiceImpl svc = new CustomerFundAccountServiceImpl(
                accountMapper, txnMapper, customerMapper, serialService, verifyProvider, gatewayProvider,
                mock(DataScopeService.class), customerManager);

        // 1. Unverified account routed to external/async channel without explicit channelCode must fail BEFORE gateway call
        FundAccountAdjustReqVO autoReq = new FundAccountAdjustReqVO();
        autoReq.setAccountId(8L);
        autoReq.setAmount(10_000L);
        assertThrows(ServiceException.class, () -> svc.withdrawWithGateway(autoReq));
        verify(gwPort, never()).submitCustomerCapital(any());

        // 2. Verified account reserves funds atomically BEFORE calling gateway, and finalizes after
        acc.setVerifyStatus(1);
        when(gwPort.requiresVerifiedCardForWithdraw("cmb-direct", null)).thenReturn(true);
        when(customerManager.reserveForWithdrawAtomically(eq(8L), eq(10_000L), anyString(), anyString(), anyString()))
                .thenReturn(777L);
        when(gwPort.submitCustomerCapital(any())).thenReturn(
                new CustomerFundGatewayPort.CapitalTransferResult(
                        true, true, false, "cmb-direct", "GW001", "CMB001", "accepted"));

        FundAccountAdjustReqVO okReq = new FundAccountAdjustReqVO();
        okReq.setAccountId(8L);
        okReq.setAmount(10_000L);
        okReq.setChannelCode("cmb-direct");
        svc.withdrawWithGateway(okReq);

        InOrder order = inOrder(customerManager, gwPort);
        order.verify(customerManager).reserveForWithdrawAtomically(eq(8L), eq(10_000L), anyString(), anyString(), anyString());
        order.verify(gwPort).submitCustomerCapital(any());
        order.verify(customerManager).finalizeWithdrawOutcomeAtomically(
                eq(8L), eq(777L), eq(10_000L), eq(true), eq(true), eq("GW001"), eq("cmb-direct"), anyString(), anyString(), anyString());
    }

    @SuppressWarnings("unchecked")
    @Test
    void fundAccountOpsRejectCrossOrgOrCrossBookAccess() {
        CustomerFundAccountMapper accountMapper = mock(CustomerFundAccountMapper.class);
        CustomerFundTxnMapper txnMapper = mock(CustomerFundTxnMapper.class);
        CustomerMapper customerMapper = mock(CustomerMapper.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);
        CustomerManager customerManager = mock(CustomerManager.class);

        CustomerFundAccountDO hqAcc = new CustomerFundAccountDO();
        hqAcc.setId(1L);
        hqAcc.setCustomerId(1L);
        hqAcc.setStatus(0);
        hqAcc.setBookCode("BOOK-HQ");
        when(accountMapper.selectById(1L)).thenReturn(hqAcc);

        CustomerDO hqCust = new CustomerDO();
        hqCust.setId(1L);
        hqCust.setOrgCode("HQ");
        hqCust.setOwnerUserId(1L);
        when(customerMapper.selectById(1L)).thenReturn(hqCust);
        doThrow(new ServiceException(1002006001, "无权访问跨机构/跨账套数据"))
                .when(dataScopeService).checkOrgAndOwner("HQ", 1L);

        CustomerFundAccountServiceImpl svc = new CustomerFundAccountServiceImpl(
                accountMapper, txnMapper, customerMapper, mock(SerialService.class),
                mock(ObjectProvider.class), mock(ObjectProvider.class), dataScopeService, customerManager);

        FundAccountAdjustReqVO rc = new FundAccountAdjustReqVO();
        rc.setAccountId(1L);
        rc.setAmount(10_000L);
        assertThrows(ServiceException.class, () -> svc.rechargeWithGateway(rc));
        assertThrows(ServiceException.class, () -> svc.withdrawWithGateway(rc));
        assertThrows(ServiceException.class, () -> svc.updateAccountStatus(1L, 1));
        assertThrows(ServiceException.class, () -> svc.getFundTxnPage(1L, null, 1, 10));
        verify(customerManager, never()).updateFundAccountStatusAtomically(anyLong(), anyInt(), anyString());
    }
}
