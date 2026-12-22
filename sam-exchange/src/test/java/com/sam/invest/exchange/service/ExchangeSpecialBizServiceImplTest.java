package com.sam.invest.exchange.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.customer.service.CustomerFundAccountService;
import com.sam.invest.exchange.controller.vo.ExchangeCbondReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeEtfOrderReqVO;
import com.sam.invest.exchange.dal.dataobject.ExchangeCorporateActionDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeEtfPcfDO;
import com.sam.invest.exchange.dal.dataobject.ExchangePositionDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeSecurityDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeSpecialOrderDO;
import com.sam.invest.exchange.dal.mysql.ExchangeClearingReconMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeCorporateActionMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeEtfPcfMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeExecutionMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeMarketSessionMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeOrderMapper;
import com.sam.invest.exchange.dal.mysql.ExchangePositionLotMapper;
import com.sam.invest.exchange.dal.mysql.ExchangePositionMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeQuoteSnapshotMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeSecurityMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeShareholderAccountMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeSpecialOrderMapper;
import com.sam.invest.exchange.fee.ExchangeFeeCalculator;
import com.sam.invest.exchange.service.manager.ExchangeManager;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExchangeSpecialBizServiceImplTest {

    @BeforeAll
    static void initLambdaCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, ExchangeCorporateActionDO.class);
        TableInfoHelper.initTableInfo(assistant, ExchangeEtfPcfDO.class);
        TableInfoHelper.initTableInfo(assistant, ExchangePositionDO.class);
        TableInfoHelper.initTableInfo(assistant, ExchangeSecurityDO.class);
        TableInfoHelper.initTableInfo(assistant, ExchangeSpecialOrderDO.class);
    }

    @Test
    void corporateActionXdXrDividendTaxAndBonusShares() {
        ExchangeSecurityMapper secMapper = mock(ExchangeSecurityMapper.class);
        ExchangePositionMapper posMapper = mock(ExchangePositionMapper.class);
        ExchangeCorporateActionMapper caMapper = mock(ExchangeCorporateActionMapper.class);
        CustomerFundAccountService fundService = mock(CustomerFundAccountService.class);

        ExchangeManager manager = new ExchangeManager(
                secMapper, mock(ExchangeShareholderAccountMapper.class),
                mock(ExchangeMarketSessionMapper.class), mock(ExchangeQuoteSnapshotMapper.class),
                posMapper, mock(ExchangePositionLotMapper.class),
                mock(ExchangeOrderMapper.class), mock(ExchangeExecutionMapper.class),
                mock(ExchangeClearingReconMapper.class), caMapper,
                mock(ExchangeEtfPcfMapper.class), mock(ExchangeSpecialOrderMapper.class),
                new ExchangeFeeCalculator(), fundService);

        ExchangeCorporateActionDO ca = new ExchangeCorporateActionDO();
        ca.setId(1L);
        ca.setActionNo("CA261222000001");
        ca.setExchange("SSE");
        ca.setSecurityCode("600036");
        ca.setActionType("DIVIDEND");
        ca.setCashDivPer10(new BigDecimal("10.00"));
        ca.setBonusRatioPer10(new BigDecimal("10.00"));
        ca.setRightsRatioPer10(BigDecimal.ZERO);
        ca.setHoldingDaysBucket("1M_1Y"); // 10% tax
        ca.setStatus("DRAFT");

        ExchangeSecurityDO sec = new ExchangeSecurityDO();
        sec.setId(2L);
        sec.setPrevClose(new BigDecimal("20.00"));

        ExchangePositionDO pos = new ExchangePositionDO();
        pos.setId(5L);
        pos.setCustomerId(1L);
        pos.setShareholderId(10L);
        pos.setExchange("SSE");
        pos.setSecurityCode("600036");
        pos.setTotalQty(1000L);
        pos.setAvailableQty(1000L);
        pos.setAvgCost(new BigDecimal("18.0000"));

        when(caMapper.selectById(1L)).thenReturn(ca);
        when(caMapper.update(eq(null), any())).thenReturn(1);
        when(secMapper.selectOne(any())).thenReturn(sec);
        when(posMapper.selectList(any())).thenReturn(List.of(pos));
        when(posMapper.selectForUpdate(1L, 10L, "SSE", "600036")).thenReturn(pos);

        ExchangeCorporateActionDO res = manager.executeCorporateActionAtomically(1L, "system");
        assertEquals("EXECUTED", res.getStatus());
        assertEquals(100000L, res.getTotalCashFen());
        assertEquals(10000L, res.getTotalTaxFen());
        assertEquals(1000L, res.getTotalSharesAdded());
        verify(fundService).creditInflow(eq(1L), eq(null), eq("EX_DIV"), eq(90000L),
                eq("CA261222000001"), any(), any());
    }

    @Test
    void etfCreationSettlesCashDifferenceAndCreditsShares() {
        ExchangeEtfPcfMapper pcfMapper = mock(ExchangeEtfPcfMapper.class);
        ExchangeSpecialOrderMapper spMapper = mock(ExchangeSpecialOrderMapper.class);
        ExchangePositionMapper posMapper = mock(ExchangePositionMapper.class);
        CustomerFundAccountService fundService = mock(CustomerFundAccountService.class);
        SerialService serialService = mock(SerialService.class);

        ExchangeManager manager = new ExchangeManager(
                mock(ExchangeSecurityMapper.class), mock(ExchangeShareholderAccountMapper.class),
                mock(ExchangeMarketSessionMapper.class), mock(ExchangeQuoteSnapshotMapper.class),
                posMapper, mock(ExchangePositionLotMapper.class),
                mock(ExchangeOrderMapper.class), mock(ExchangeExecutionMapper.class),
                mock(ExchangeClearingReconMapper.class), mock(ExchangeCorporateActionMapper.class),
                pcfMapper, spMapper, new ExchangeFeeCalculator(), fundService);

        ExchangeEtfPcfDO pcf = new ExchangeEtfPcfDO();
        pcf.setPcfNo("PCF261222000001");
        pcf.setExchange("SSE");
        pcf.setEtfCode("951300");
        pcf.setEtfName("沪深300ETF");
        pcf.setCreationUnitShares(1_000_000L);
        pcf.setEstimateCashFen(100_000L);
        pcf.setCashComponentFen(120_000L);
        pcf.setNavPerUnit(new BigDecimal("3.8500"));

        when(pcfMapper.selectOne(any())).thenReturn(pcf);
        when(serialService.dateKey("SP")).thenReturn("SP261222");
        when(serialService.nextFormatted("SP261222", 6)).thenReturn("000001");
        when(fundService.freezeForPurchase(eq(1L), any(), eq(70_000L), any())).thenReturn(501L);

        ExchangeSpecialBizServiceImpl svc = new ExchangeSpecialBizServiceImpl(
                mock(ExchangeCorporateActionMapper.class), pcfMapper, spMapper,
                mock(ExchangeSecurityMapper.class), manager, serialService);

        ExchangeEtfOrderReqVO req = new ExchangeEtfOrderReqVO();
        req.setCustomerId(1L);
        req.setShareholderId(10L);
        req.setExchange("SSE");
        req.setEtfCode("951300");
        req.setBizCategory("ETF_CREATE");
        req.setBasketCount(1L);
        req.setCashSubAmountYuan(new BigDecimal("500.00"));
        req.setTradeDate(LocalDate.of(2026, 12, 22));

        ExchangeSpecialOrderDO order = svc.submitEtfCreationOrRedemption(req);
        assertEquals(1_000_000L, order.getTargetQty());
        assertEquals(70_000L, order.getCashDiffFen());
        verify(fundService).deductFrozenForPurchase(501L, 70_000L, "SP261222000001", "SP261222000001");
        verify(posMapper).insert(any(ExchangePositionDO.class));
    }

    @Test
    void cbondConversionCalculatesSharesAndFractionalCashAndRedeemAlert() {
        ExchangePositionMapper posMapper = mock(ExchangePositionMapper.class);
        ExchangeSpecialOrderMapper spMapper = mock(ExchangeSpecialOrderMapper.class);
        CustomerFundAccountService fundService = mock(CustomerFundAccountService.class);
        SerialService serialService = mock(SerialService.class);

        ExchangeManager manager = new ExchangeManager(
                mock(ExchangeSecurityMapper.class), mock(ExchangeShareholderAccountMapper.class),
                mock(ExchangeMarketSessionMapper.class), mock(ExchangeQuoteSnapshotMapper.class),
                posMapper, mock(ExchangePositionLotMapper.class),
                mock(ExchangeOrderMapper.class), mock(ExchangeExecutionMapper.class),
                mock(ExchangeClearingReconMapper.class), mock(ExchangeCorporateActionMapper.class),
                mock(ExchangeEtfPcfMapper.class), spMapper, new ExchangeFeeCalculator(), fundService);

        ExchangePositionDO cbPos = new ExchangePositionDO();
        cbPos.setId(9L);
        cbPos.setTotalQty(100L);
        cbPos.setAvailableQty(100L);
        when(posMapper.selectForUpdate(1L, 10L, "SSE", "113050")).thenReturn(cbPos);
        when(serialService.dateKey("SP")).thenReturn("SP261222");
        when(serialService.nextFormatted("SP261222", 6)).thenReturn("000002", "000003");

        ExchangeSpecialBizServiceImpl svc = new ExchangeSpecialBizServiceImpl(
                mock(ExchangeCorporateActionMapper.class), mock(ExchangeEtfPcfMapper.class), spMapper,
                mock(ExchangeSecurityMapper.class), manager, serialService);

        // 10 bonds * 100 = 1000 yuan / 15.00 = 66 shares + 10.00 yuan (1000 fen) fractional cash
        ExchangeCbondReqVO conv = new ExchangeCbondReqVO();
        conv.setCustomerId(1L);
        conv.setShareholderId(10L);
        conv.setExchange("SSE");
        conv.setCbondCode("113050");
        conv.setBizCategory("CBOND_CONVERT");
        conv.setApplyQty(10L);
        conv.setStockCode("600036");
        conv.setActionPrice(new BigDecimal("15.00"));

        ExchangeSpecialOrderDO convOrder = svc.submitCbondAction(conv);
        assertEquals(66L, convOrder.getTargetQty());
        assertEquals(1000L, convOrder.getCashDiffFen());
        verify(fundService).creditInflow(eq(1L), eq(null), eq("CBOND_FRAC"), eq(1000L), any(), any(), any());

        // Redeem alert: 13.50 >= 10.00 * 1.30 -> ALERTED
        ExchangeCbondReqVO alert = new ExchangeCbondReqVO();
        alert.setCustomerId(1L);
        alert.setShareholderId(10L);
        alert.setExchange("SSE");
        alert.setCbondCode("113050");
        alert.setBizCategory("CBOND_REDEEM_ALERT");
        alert.setApplyQty(10L);
        alert.setStockCode("600036");
        alert.setActionPrice(new BigDecimal("10.00"));
        alert.setUnderlyingPrice(new BigDecimal("13.50"));

        ExchangeSpecialOrderDO alertOrder = svc.submitCbondAction(alert);
        assertEquals("ALERTED", alertOrder.getStatus());
    }
}
