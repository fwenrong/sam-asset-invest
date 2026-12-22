package com.sam.invest.exchange.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.exchange.controller.vo.ExchangeCbondReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeCorporateActionSaveReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeEtfOrderReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeEtfPcfSaveReqVO;
import com.sam.invest.exchange.dal.dataobject.ExchangeCorporateActionDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeEtfPcfDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeSecurityDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeSpecialOrderDO;
import com.sam.invest.exchange.dal.mysql.ExchangeCorporateActionMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeEtfPcfMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeSecurityMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeSpecialOrderMapper;
import com.sam.invest.exchange.enums.ErrorCodeConstants;
import com.sam.invest.exchange.service.manager.ExchangeManager;
import com.sam.invest.system.util.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ExchangeSpecialBizServiceImpl implements ExchangeSpecialBizService {

    private final ExchangeCorporateActionMapper corporateActionMapper;
    private final ExchangeEtfPcfMapper etfPcfMapper;
    private final ExchangeSpecialOrderMapper specialOrderMapper;
    private final ExchangeSecurityMapper securityMapper;
    private final ExchangeManager exchangeManager;
    private final SerialService serialService;

    @Override
    public ExchangeCorporateActionDO saveCorporateAction(ExchangeCorporateActionSaveReqVO reqVO) {
        String exchange = reqVO.getExchange().trim().toUpperCase();
        String code = reqVO.getSecurityCode().trim();
        ExchangeSecurityDO sec = securityMapper.selectOne(new LambdaQueryWrapper<ExchangeSecurityDO>()
                .eq(ExchangeSecurityDO::getExchange, exchange)
                .eq(ExchangeSecurityDO::getSecurityCode, code)
                .last("LIMIT 1"));
        if (sec == null) {
            throw ErrorCodeConstants.SECURITY_NOT_EXISTS.exception();
        }
        String operator = SecurityUtils.getUsernameOrSystem();
        String key = serialService.dateKey("CA");
        ExchangeCorporateActionDO ca = new ExchangeCorporateActionDO();
        ca.setActionNo(key + serialService.nextFormatted(key, 6));
        ca.setExchange(exchange);
        ca.setSecurityCode(code);
        ca.setSecurityName(sec.getSecurityName());
        ca.setActionType(reqVO.getActionType().trim().toUpperCase());
        ca.setRecordDate(reqVO.getRecordDate());
        ca.setExDate(reqVO.getExDate());
        ca.setCashDivPer10(reqVO.getCashDivPer10() != null ? reqVO.getCashDivPer10() : BigDecimal.ZERO);
        ca.setBonusRatioPer10(reqVO.getBonusRatioPer10() != null ? reqVO.getBonusRatioPer10() : BigDecimal.ZERO);
        ca.setRightsRatioPer10(reqVO.getRightsRatioPer10() != null ? reqVO.getRightsRatioPer10() : BigDecimal.ZERO);
        ca.setRightsPrice(reqVO.getRightsPrice() != null ? reqVO.getRightsPrice() : BigDecimal.ZERO);
        ca.setHoldingDaysBucket(StringUtils.hasText(reqVO.getHoldingDaysBucket())
                ? reqVO.getHoldingDaysBucket().trim().toUpperCase() : "1M_1Y");
        ca.setStatus("DRAFT");
        ca.setTotalCashFen(0L);
        ca.setTotalTaxFen(0L);
        ca.setTotalSharesAdded(0L);
        ca.setAffectedPositions(0);
        ca.setRemark(reqVO.getRemark());
        ca.setCreator(operator);
        ca.setUpdater(operator);
        return exchangeManager.saveCorporateActionAtomically(ca);
    }

    @Override
    public List<ExchangeCorporateActionDO> listCorporateActions(String exchange, String securityCode) {
        String normEx = StringUtils.hasText(exchange) ? exchange.trim().toUpperCase() : null;
        String code = StringUtils.hasText(securityCode) ? securityCode.trim() : null;
        return corporateActionMapper.selectList(new LambdaQueryWrapper<ExchangeCorporateActionDO>()
                .eq(StringUtils.hasText(normEx), ExchangeCorporateActionDO::getExchange, normEx)
                .eq(StringUtils.hasText(code), ExchangeCorporateActionDO::getSecurityCode, code)
                .orderByDesc(ExchangeCorporateActionDO::getId));
    }

    @Override
    public ExchangeCorporateActionDO executeCorporateAction(Long actionId) {
        return exchangeManager.executeCorporateActionAtomically(actionId, SecurityUtils.getUsernameOrSystem());
    }

    @Override
    public ExchangeEtfPcfDO saveEtfPcf(ExchangeEtfPcfSaveReqVO reqVO) {
        String exchange = reqVO.getExchange().trim().toUpperCase();
        String etfCode = reqVO.getEtfCode().trim();
        ExchangeSecurityDO sec = securityMapper.selectOne(new LambdaQueryWrapper<ExchangeSecurityDO>()
                .eq(ExchangeSecurityDO::getExchange, exchange)
                .eq(ExchangeSecurityDO::getSecurityCode, etfCode)
                .last("LIMIT 1"));
        String etfName = StringUtils.hasText(reqVO.getEtfName())
                ? reqVO.getEtfName().trim()
                : (sec != null ? sec.getSecurityName() : etfCode);
        String operator = SecurityUtils.getUsernameOrSystem();
        String key = serialService.dateKey("PCF");

        ExchangeEtfPcfDO pcf = new ExchangeEtfPcfDO();
        pcf.setPcfNo(key + serialService.nextFormatted(key, 6));
        pcf.setTradeDate(reqVO.getTradeDate() != null ? reqVO.getTradeDate() : LocalDate.now());
        pcf.setExchange(exchange);
        pcf.setEtfCode(etfCode);
        pcf.setEtfName(etfName);
        pcf.setCreationUnitShares(reqVO.getCreationUnitShares());
        pcf.setEstimateCashFen(MoneyUtil.toFen(reqVO.getEstimateCashYuan() != null ? reqVO.getEstimateCashYuan() : BigDecimal.ZERO));
        pcf.setCashComponentFen(MoneyUtil.toFen(reqVO.getCashComponentYuan() != null ? reqVO.getCashComponentYuan() : BigDecimal.ZERO));
        pcf.setMaxCashSubRatio(reqVO.getMaxCashSubRatio() != null ? reqVO.getMaxCashSubRatio() : new BigDecimal("0.5000"));
        pcf.setNavPerUnit(reqVO.getNavPerUnit() != null ? reqVO.getNavPerUnit() : BigDecimal.ONE);
        pcf.setComponentsJson(reqVO.getComponentsJson());
        pcf.setStatus("PUBLISHED");
        pcf.setCreator(operator);
        pcf.setUpdater(operator);
        return exchangeManager.saveEtfPcfAtomically(pcf);
    }

    @Override
    public List<ExchangeEtfPcfDO> listEtfPcfs(String exchange, String etfCode) {
        String normEx = StringUtils.hasText(exchange) ? exchange.trim().toUpperCase() : null;
        String code = StringUtils.hasText(etfCode) ? etfCode.trim() : null;
        return etfPcfMapper.selectList(new LambdaQueryWrapper<ExchangeEtfPcfDO>()
                .eq(StringUtils.hasText(normEx), ExchangeEtfPcfDO::getExchange, normEx)
                .eq(StringUtils.hasText(code), ExchangeEtfPcfDO::getEtfCode, code)
                .orderByDesc(ExchangeEtfPcfDO::getTradeDate, ExchangeEtfPcfDO::getId));
    }

    @Override
    public ExchangeSpecialOrderDO submitEtfCreationOrRedemption(ExchangeEtfOrderReqVO reqVO) {
        String exchange = reqVO.getExchange().trim().toUpperCase();
        String etfCode = reqVO.getEtfCode().trim();
        String cat = reqVO.getBizCategory().trim().toUpperCase();
        LocalDate bizDate = reqVO.getTradeDate() != null ? reqVO.getTradeDate() : LocalDate.now();

        ExchangeEtfPcfDO pcf = etfPcfMapper.selectOne(new LambdaQueryWrapper<ExchangeEtfPcfDO>()
                .eq(ExchangeEtfPcfDO::getTradeDate, bizDate)
                .eq(ExchangeEtfPcfDO::getExchange, exchange)
                .eq(ExchangeEtfPcfDO::getEtfCode, etfCode)
                .last("LIMIT 1"));
        if (pcf == null) {
            pcf = etfPcfMapper.selectOne(new LambdaQueryWrapper<ExchangeEtfPcfDO>()
                    .eq(ExchangeEtfPcfDO::getExchange, exchange)
                    .eq(ExchangeEtfPcfDO::getEtfCode, etfCode)
                    .orderByDesc(ExchangeEtfPcfDO::getTradeDate)
                    .last("LIMIT 1"));
        }
        if (pcf == null) {
            throw ErrorCodeConstants.ETF_PCF_NOT_EXISTS.exception();
        }

        long totalShares = reqVO.getBasketCount() * pcf.getCreationUnitShares();
        long preCashSubFen = MoneyUtil.toFen(reqVO.getCashSubAmountYuan() != null ? reqVO.getCashSubAmountYuan() : BigDecimal.ZERO);
        long actualCashCompFen = (pcf.getCashComponentFen() != null ? pcf.getCashComponentFen() : 0L) * reqVO.getBasketCount();
        long estCashCompFen = (pcf.getEstimateCashFen() != null ? pcf.getEstimateCashFen() : 0L) * reqVO.getBasketCount();
        // 现金替代多退少补：实际现金差额 + 预估替代款 - 预估现金差额
        long cashDiffFen = actualCashCompFen + preCashSubFen - estCashCompFen;

        String operator = SecurityUtils.getUsernameOrSystem();
        String key = serialService.dateKey("SP");
        ExchangeSpecialOrderDO order = new ExchangeSpecialOrderDO();
        order.setBizNo(key + serialService.nextFormatted(key, 6));
        order.setBizCategory(cat);
        order.setCustomerId(reqVO.getCustomerId());
        order.setShareholderId(reqVO.getShareholderId());
        order.setFundAccountId(reqVO.getFundAccountId());
        order.setExchange(exchange);
        order.setSecurityCode(etfCode);
        order.setSecurityName(pcf.getEtfName());
        order.setApplyQty(reqVO.getBasketCount());
        order.setTargetCode(etfCode);
        order.setTargetQty(totalShares);
        order.setConvertPrice(pcf.getNavPerUnit());
        order.setCashDiffFen(cashDiffFen);
        order.setStatus("CONFIRMED");
        order.setDetailJson("{\"pcfNo\":\"" + pcf.getPcfNo() + "\",\"actualCashCompFen\":" + actualCashCompFen + "}");
        order.setBizDate(bizDate);
        order.setCreator(operator);
        order.setUpdater(operator);

        return exchangeManager.executeSpecialOrderAtomically(order, pcf.getNavPerUnit(), operator);
    }

    @Override
    public ExchangeSpecialOrderDO submitCbondAction(ExchangeCbondReqVO reqVO) {
        String exchange = reqVO.getExchange().trim().toUpperCase();
        String code = reqVO.getCbondCode().trim();
        String cat = reqVO.getBizCategory().trim().toUpperCase();
        ExchangeSecurityDO sec = securityMapper.selectOne(new LambdaQueryWrapper<ExchangeSecurityDO>()
                .eq(ExchangeSecurityDO::getExchange, exchange)
                .eq(ExchangeSecurityDO::getSecurityCode, code)
                .last("LIMIT 1"));
        String secName = sec != null ? sec.getSecurityName() : code;

        String operator = SecurityUtils.getUsernameOrSystem();
        String key = serialService.dateKey("SP");
        ExchangeSpecialOrderDO order = new ExchangeSpecialOrderDO();
        order.setBizNo(key + serialService.nextFormatted(key, 6));
        order.setBizCategory(cat);
        order.setCustomerId(reqVO.getCustomerId());
        order.setShareholderId(reqVO.getShareholderId());
        order.setFundAccountId(reqVO.getFundAccountId());
        order.setExchange(exchange);
        order.setSecurityCode(code);
        order.setSecurityName(secName);
        order.setApplyQty(reqVO.getApplyQty());
        order.setTargetCode(reqVO.getStockCode());
        order.setBizDate(LocalDate.now());
        order.setCreator(operator);
        order.setUpdater(operator);

        if ("CBOND_CONVERT".equals(cat)) {
            BigDecimal convertPrice = reqVO.getActionPrice();
            if (convertPrice == null || convertPrice.compareTo(BigDecimal.ZERO) <= 0 || !StringUtils.hasText(reqVO.getStockCode())) {
                throw ErrorCodeConstants.CBOND_OPERATION_INVALID.exception();
            }
            // 每张面值 100 元
            BigDecimal faceTotal = BigDecimal.valueOf(reqVO.getApplyQty()).multiply(new BigDecimal("100"));
            long shares = faceTotal.divide(convertPrice, 0, RoundingMode.DOWN).longValue();
            BigDecimal usedAmt = convertPrice.multiply(BigDecimal.valueOf(shares));
            long fracCashFen = MoneyUtil.toFen(faceTotal.subtract(usedAmt).max(BigDecimal.ZERO));
            order.setTargetQty(shares);
            order.setConvertPrice(convertPrice);
            order.setCashDiffFen(fracCashFen);
            order.setStatus("CONFIRMED");
            order.setDetailJson("{\"faceYuan\":" + faceTotal.toPlainString() + ",\"shares\":" + shares + ",\"fracFen\":" + fracCashFen + "}");
        } else if ("CBOND_PUTBACK".equals(cat) || "CBOND_MATURITY".equals(cat)) {
            BigDecimal redeemPrice = reqVO.getActionPrice() != null && reqVO.getActionPrice().compareTo(BigDecimal.ZERO) > 0
                    ? reqVO.getActionPrice()
                    : ("CBOND_PUTBACK".equals(cat) ? new BigDecimal("100.50") : new BigDecimal("106.00"));
            long payoutFen = MoneyUtil.toFen(redeemPrice.multiply(BigDecimal.valueOf(reqVO.getApplyQty())));
            order.setTargetQty(0L);
            order.setConvertPrice(redeemPrice);
            order.setCashDiffFen(payoutFen);
            order.setStatus("CONFIRMED");
            order.setDetailJson("{\"redeemPrice\":" + redeemPrice.toPlainString() + ",\"payoutFen\":" + payoutFen + "}");
        } else if ("CBOND_REDEEM_ALERT".equals(cat)) {
            BigDecimal convertPrice = reqVO.getActionPrice() != null ? reqVO.getActionPrice() : new BigDecimal("10.00");
            BigDecimal triggerPrice = convertPrice.multiply(new BigDecimal("1.30")).setScale(2, RoundingMode.HALF_UP);
            boolean triggered = reqVO.getUnderlyingPrice() != null && reqVO.getUnderlyingPrice().compareTo(triggerPrice) >= 0;
            order.setTargetQty(0L);
            order.setConvertPrice(convertPrice);
            order.setCashDiffFen(0L);
            order.setStatus(triggered ? "ALERTED" : "CONFIRMED");
            order.setDetailJson("{\"triggerPrice\":" + triggerPrice.toPlainString()
                    + ",\"underlyingPrice\":" + (reqVO.getUnderlyingPrice() != null ? reqVO.getUnderlyingPrice().toPlainString() : "0")
                    + ",\"triggered\":" + triggered + "}");
        } else {
            throw ErrorCodeConstants.CBOND_OPERATION_INVALID.exception();
        }

        return exchangeManager.executeSpecialOrderAtomically(order, order.getConvertPrice(), operator);
    }

    @Override
    public List<ExchangeSpecialOrderDO> listSpecialOrders(String bizCategory, String exchange) {
        String cat = StringUtils.hasText(bizCategory) ? bizCategory.trim().toUpperCase() : null;
        String normEx = StringUtils.hasText(exchange) ? exchange.trim().toUpperCase() : null;
        return specialOrderMapper.selectList(new LambdaQueryWrapper<ExchangeSpecialOrderDO>()
                .eq(StringUtils.hasText(cat), ExchangeSpecialOrderDO::getBizCategory, cat)
                .eq(StringUtils.hasText(normEx), ExchangeSpecialOrderDO::getExchange, normEx)
                .orderByDesc(ExchangeSpecialOrderDO::getId));
    }
}
