package com.sam.invest.trade.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.lock.DistributedLockService;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.customer.service.CustomerFundAccountService;
import com.sam.invest.customer.service.CustomerService;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.trade.controller.vo.OrderCancelReqVO;
import com.sam.invest.trade.controller.vo.OrderCreateReqVO;
import com.sam.invest.trade.controller.vo.OrderRespVO;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.dal.dataobject.TradeOrderLogDO;
import com.sam.invest.trade.dal.mysql.FundSwitchOrderMapper;
import com.sam.invest.trade.dal.mysql.TradeOrderLogMapper;
import com.sam.invest.trade.dal.mysql.TradeOrderMapper;
import com.sam.invest.trade.enums.ErrorCodeConstants;
import com.sam.invest.trade.service.manager.TradeOrderManager;
import com.sam.invest.trade.service.port.TradeHoldingPort;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TradeOrderServiceImplTest {

    @BeforeAll
    static void initMybatisPlusCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, TradeOrderDO.class);
        TableInfoHelper.initTableInfo(assistant, TradeOrderLogDO.class);
    }

    private TradeOrderServiceImpl createService(TradeOrderMapper orderMapper,
                                                TradeOrderLogMapper logMapper,
                                                CustomerService customerService,
                                                ProductService productService,
                                                SerialService serialService,
                                                TradeCalendarService calendarService,
                                                DataScopeService dataScopeService,
                                                TradeOrderManager manager,
                                                ApplicationEventPublisher publisher) {
        when(dataScopeService.getCurrentUserScope()).thenReturn(DataScopeInfo.systemUnrestricted());
        return new TradeOrderServiceImpl(
                orderMapper, logMapper, mock(FundSwitchOrderMapper.class),
                customerService, mock(CustomerFundAccountService.class), productService,
                new FeeCalculator(), mock(TradeHoldingPort.class), mock(TradeRiskRuleHelper.class),
                serialService, calendarService, mock(DistributedLockService.class),
                publisher, dataScopeService, manager);
    }

    @Test
    void createOrderReturnsExistingOrderOnDuplicateClientReqId() {
        TradeOrderMapper orderMapper = mock(TradeOrderMapper.class);
        TradeOrderLogMapper logMapper = mock(TradeOrderLogMapper.class);
        CustomerService customerService = mock(CustomerService.class);
        ProductService productService = mock(ProductService.class);
        SerialService serialService = mock(SerialService.class);
        TradeCalendarService calendarService = mock(TradeCalendarService.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);
        TradeOrderManager manager = mock(TradeOrderManager.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);

        TradeOrderDO existed = new TradeOrderDO();
        existed.setId(42L);
        existed.setOrderNo("SG26121800000042");
        existed.setOrgCode("HQ");
        existed.setStatus("SUBMIT");
        existed.setBizType(0);
        when(orderMapper.selectByClientReqId("idem-42")).thenReturn(existed);
        when(orderMapper.selectById(42L)).thenReturn(existed);
        when(logMapper.selectListByOrderId(42L)).thenReturn(List.of());

        TradeOrderServiceImpl svc = createService(orderMapper, logMapper, customerService, productService,
                serialService, calendarService, dataScopeService, manager, publisher);

        OrderCreateReqVO req = new OrderCreateReqVO();
        req.setClientReqId("idem-42");
        req.setBizType(0);
        OrderRespVO resp = svc.createOrder(req);

        assertEquals("SG26121800000042", resp.getOrderNo());
        verify(productService, never()).getValidProduct(any());
        verify(manager, never()).commitOrderAtomically(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void cancelAndCallbackConfirmEnforceCoolingAndStatusStateGuards() {
        TradeOrderMapper orderMapper = mock(TradeOrderMapper.class);
        TradeOrderLogMapper logMapper = mock(TradeOrderLogMapper.class);
        CustomerService customerService = mock(CustomerService.class);
        ProductService productService = mock(ProductService.class);
        SerialService serialService = mock(SerialService.class);
        TradeCalendarService calendarService = mock(TradeCalendarService.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);
        TradeOrderManager manager = mock(TradeOrderManager.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);

        TradeOrderServiceImpl svc = createService(orderMapper, logMapper, customerService, productService,
                serialService, calendarService, dataScopeService, manager, publisher);

        // Non-cooling PAID order cannot be cancelled
        TradeOrderDO paidOrder = new TradeOrderDO();
        paidOrder.setId(10L);
        paidOrder.setOrgCode("HQ");
        paidOrder.setStatus("PAID");
        paidOrder.setCallbackConfirmed(0);
        when(orderMapper.selectById(10L)).thenReturn(paidOrder);

        OrderCancelReqVO cancelReq = new OrderCancelReqVO();
        cancelReq.setId(10L);
        cancelReq.setReason("想撤单");
        ServiceException ex = assertThrows(ServiceException.class, () -> svc.cancelOrder(cancelReq));
        assertEquals(ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.getCode(), ex.getCode());

        // Cooling-period PAID order (callbackConfirmed=1) can be cancelled without loss & rejects callback cleanly
        paidOrder.setCallbackConfirmed(1);
        paidOrder.setOrderNo("SG26121800000010");
        when(logMapper.selectListByOrderId(10L)).thenReturn(List.of());
        svc.confirmCallback(10L, false, "风险过高放弃");
        verify(manager).rejectCallbackAndCancelAtomically(eq(paidOrder), anyString(), eq("回访拒绝无损撤单：风险过高放弃"));
        verify(publisher).publishEvent(any(Object.class));
    }

    @Test
    void splitDeferredRedeemOrderAdvancesApplyAndConfirmTradingDays() {
        TradeOrderMapper orderMapper = mock(TradeOrderMapper.class);
        TradeOrderLogMapper logMapper = mock(TradeOrderLogMapper.class);
        CustomerService customerService = mock(CustomerService.class);
        ProductService productService = mock(ProductService.class);
        SerialService serialService = mock(SerialService.class);
        TradeCalendarService calendarService = mock(TradeCalendarService.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);
        TradeOrderManager manager = mock(TradeOrderManager.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);

        String prefix = "SH" + com.sam.invest.common.util.SerialNoGenerator.datePrefix();
        when(serialService.nextFormatted(prefix, 8)).thenReturn("00000077");

        LocalDate nextDay = LocalDate.of(2026, 12, 21);
        LocalDate confirmDay = LocalDate.of(2026, 12, 22);
        when(calendarService.addTradingDays(nextDay, 1)).thenReturn(confirmDay);
        when(manager.insertSplitDeferredOrderAtomically(any(), any(), any(), any())).thenAnswer(i -> i.getArgument(0));

        TradeOrderDO src = new TradeOrderDO();
        src.setOrderNo("SH26121800000001");
        src.setCustomerId(3L);
        src.setCustomerName("客户");
        src.setProductId(2L);
        src.setProductCode("910002");
        src.setProductName("均衡混合");
        src.setNav(new BigDecimal("1.2500"));
        src.setOrgCode("SH");

        TradeOrderServiceImpl svc = createService(orderMapper, logMapper, customerService, productService,
                serialService, calendarService, dataScopeService, manager, publisher);
        svc.splitDeferredRedeemOrder(src, new BigDecimal("400.00"), nextDay, "ta_ops");

        ArgumentCaptor<TradeOrderDO> cap = ArgumentCaptor.forClass(TradeOrderDO.class);
        verify(manager).insertSplitDeferredOrderAtomically(
                cap.capture(), eq("SH26121800000001"), eq(new BigDecimal("400.00")), eq("ta_ops"));
        assertEquals(prefix + "00000077", cap.getValue().getOrderNo());
        assertEquals("SH", cap.getValue().getOrgCode());
        assertEquals(nextDay, cap.getValue().getApplyDate());
        assertEquals(confirmDay, cap.getValue().getConfirmDate());
        assertEquals(50_000L, cap.getValue().getAmount()); // 400.00 * 1.25 = 500.00 yuan = 50,000 fen
    }
}
