package com.sam.invest.product.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.product.controller.vo.NavSaveReqVO;
import com.sam.invest.product.controller.vo.ProductSaveReqVO;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.dal.dataobject.ProductFeeTierDO;
import com.sam.invest.product.dal.mysql.ProductFeeTierMapper;
import com.sam.invest.product.dal.mysql.ProductMapper;
import com.sam.invest.product.dal.mysql.ProductNavMapper;
import com.sam.invest.product.enums.ErrorCodeConstants;
import com.sam.invest.product.service.manager.ProductManager;
import com.sam.invest.system.enums.ApprovalActionType;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.system.service.approval.ApprovalPolicyChecker;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProductServiceImplTest {

    @BeforeAll
    static void initMybatisPlusCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, ProductDO.class);
        TableInfoHelper.initTableInfo(assistant, ProductFeeTierDO.class);
    }

    @Test
    void createProductSetsBookDefaultsAndRejectsDuplicateCode() {
        ProductMapper productMapper = mock(ProductMapper.class);
        ProductNavMapper navMapper = mock(ProductNavMapper.class);
        ProductFeeTierMapper tierMapper = mock(ProductFeeTierMapper.class);
        TradeCalendarService calendarService = mock(TradeCalendarService.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);
        ApprovalPolicyChecker approvalChecker = mock(ApprovalPolicyChecker.class);
        ProductManager productManager = mock(ProductManager.class);

        when(dataScopeService.resolveOrgForWrite("SH_CORP")).thenReturn("SH_CORP");
        when(dataScopeService.resolveBookForWrite("BOOK-SH", "SH_CORP")).thenReturn("BOOK-SH");
        when(productManager.createProductAtomically(any())).thenReturn(66L);

        ProductServiceImpl svc = new ProductServiceImpl(
                productMapper, navMapper, tierMapper, calendarService, dataScopeService, approvalChecker, productManager);

        ProductSaveReqVO req = new ProductSaveReqVO();
        req.setProductCode("960001");
        req.setName("沪上优选基金C");
        req.setShortName("沪优C");
        req.setType(2);
        req.setShareClass("c");
        req.setFeeSalesService(new BigDecimal("0.0040"));
        req.setOrgCode("SH_CORP");
        req.setBookCode("BOOK-SH");

        Long id = svc.createProduct(req);
        assertEquals(66L, id);

        ArgumentCaptor<ProductDO> cap = ArgumentCaptor.forClass(ProductDO.class);
        verify(productManager).createProductAtomically(cap.capture());
        assertEquals("BOOK-SH", cap.getValue().getBookCode());
        assertEquals("C", cap.getValue().getShareClass());
        assertEquals(BigDecimal.ONE, cap.getValue().getNav());

        when(productMapper.selectByProductCode("960001")).thenReturn(cap.getValue());
        ServiceException dupEx = assertThrows(ServiceException.class, () -> svc.createProduct(req));
        assertEquals(ErrorCodeConstants.PRODUCT_CODE_DUPLICATE.getCode(), dupEx.getCode());
    }

    @Test
    void updateProductEnforcesDualReviewOnBankAccountChangeAndBlocksDirectFinalStatus() {
        ProductMapper productMapper = mock(ProductMapper.class);
        ProductNavMapper navMapper = mock(ProductNavMapper.class);
        ProductFeeTierMapper tierMapper = mock(ProductFeeTierMapper.class);
        TradeCalendarService calendarService = mock(TradeCalendarService.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);
        ApprovalPolicyChecker approvalChecker = mock(ApprovalPolicyChecker.class);
        ProductManager productManager = mock(ProductManager.class);

        ProductDO existing = new ProductDO();
        existing.setId(5L);
        existing.setProductCode("910005");
        existing.setType(0);
        existing.setOrgCode("HQ");
        existing.setBookCode("BOOK-HQ");
        existing.setRaiseBankAccountNo("62250001");
        existing.setStatus(0);
        when(productMapper.selectById(5L)).thenReturn(existing);

        doThrow(new ServiceException(400, "需双人复核"))
                .when(approvalChecker).checkDirectAllowed(eq(ApprovalActionType.BANK_ACCOUNT_CHANGE), anyLong(), anyString());

        ProductServiceImpl svc = new ProductServiceImpl(
                productMapper, navMapper, tierMapper, calendarService, dataScopeService, approvalChecker, productManager);

        ProductSaveReqVO req = new ProductSaveReqVO();
        req.setId(5L);
        req.setProductCode("910005");
        req.setType(0);
        req.setRaiseBankAccountNo("62259999"); // changed bank account
        assertThrows(ServiceException.class, () -> svc.updateProduct(req));

        assertThrows(ServiceException.class, () -> svc.updateStatus(5L, ProductDO.STATUS_LIQUIDATED));
    }

    @Test
    void addNavRejectsFutureAndNonTradingDaysAndResolvesPunitiveRedeemTier() {
        ProductMapper productMapper = mock(ProductMapper.class);
        ProductNavMapper navMapper = mock(ProductNavMapper.class);
        ProductFeeTierMapper tierMapper = mock(ProductFeeTierMapper.class);
        TradeCalendarService calendarService = mock(TradeCalendarService.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);
        ApprovalPolicyChecker approvalChecker = mock(ApprovalPolicyChecker.class);
        ProductManager productManager = mock(ProductManager.class);

        ProductDO prod = new ProductDO();
        prod.setId(9L);
        prod.setType(0);
        prod.setOrgCode("HQ");
        prod.setBookCode("BOOK-HQ");
        prod.setFeeRedeem(new BigDecimal("0.0050"));
        when(productMapper.selectById(9L)).thenReturn(prod);

        ProductServiceImpl svc = new ProductServiceImpl(
                productMapper, navMapper, tierMapper, calendarService, dataScopeService, approvalChecker, productManager);

        NavSaveReqVO futureNav = new NavSaveReqVO();
        futureNav.setProductId(9L);
        futureNav.setNavDate(LocalDate.now().plusDays(1));
        futureNav.setNav(new BigDecimal("1.0200"));
        ServiceException futureEx = assertThrows(ServiceException.class, () -> svc.addNav(futureNav));
        assertEquals(ErrorCodeConstants.PRODUCT_NAV_DATE_INVALID.getCode(), futureEx.getCode());

        LocalDate today = LocalDate.now();
        when(calendarService.isTradingDay(today)).thenReturn(false);
        NavSaveReqVO holidayNav = new NavSaveReqVO();
        holidayNav.setProductId(9L);
        holidayNav.setNavDate(today);
        holidayNav.setNav(new BigDecimal("1.0200"));
        ServiceException calEx = assertThrows(ServiceException.class, () -> svc.addNav(holidayNav));
        assertEquals(ErrorCodeConstants.PRODUCT_NAV_NOT_TRADING_DAY.getCode(), calEx.getCode());

        ProductFeeTierDO shortTier = new ProductFeeTierDO();
        shortTier.setThresholdMin(0L);
        shortTier.setThresholdMax(7L);
        shortTier.setFeeRate(new BigDecimal("0.0150"));
        shortTier.setIsPunitive(1);
        ProductFeeTierDO longTier = new ProductFeeTierDO();
        longTier.setThresholdMin(365L);
        longTier.setThresholdMax(null);
        longTier.setFeeRate(BigDecimal.ZERO);
        longTier.setIsPunitive(0);
        when(tierMapper.selectByProduct(9L, 1)).thenReturn(List.of(shortTier, longTier));

        FeeRateMatch punitiveMatch = svc.resolveRedeemFeeRate(prod, 3L);
        assertEquals(new BigDecimal("0.0150"), punitiveMatch.rate());
        assertTrue(punitiveMatch.punitive());

        FeeRateMatch zeroMatch = svc.resolveRedeemFeeRate(prod, 400L);
        assertEquals(BigDecimal.ZERO, zeroMatch.rate());
        assertFalse(zeroMatch.punitive());
    }
}
