package com.sam.invest.exchange.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.dal.dataobject.CustomerFundAccountDO;
import com.sam.invest.customer.service.CustomerFundAccountService;
import com.sam.invest.customer.service.CustomerService;
import com.sam.invest.exchange.broker.BrokerOrderGateway;
import com.sam.invest.exchange.controller.vo.ExchangeMarketStatusRespVO;
import com.sam.invest.exchange.controller.vo.ExchangeOrderReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeOrderRuleCheckReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeOrderRuleCheckRespVO;
import com.sam.invest.exchange.controller.vo.ExchangePositionRespVO;
import com.sam.invest.exchange.controller.vo.ExchangePreTradeCheckRespVO;
import com.sam.invest.exchange.dal.dataobject.ExchangeOrderDO;
import com.sam.invest.exchange.dal.dataobject.ExchangePositionDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeQuoteSnapshotDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeSecurityDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeShareholderAccountDO;
import com.sam.invest.exchange.dal.mysql.ExchangeOrderMapper;
import com.sam.invest.exchange.dal.mysql.ExchangePositionMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeSecurityMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeShareholderAccountMapper;
import com.sam.invest.exchange.enums.ErrorCodeConstants;
import com.sam.invest.exchange.service.manager.ExchangeManager;
import com.sam.invest.system.util.SecurityUtils;
import com.sam.invest.trade.dal.dataobject.RiskBlacklistDO;
import com.sam.invest.trade.dal.dataobject.RiskRuleVersionDO;
import com.sam.invest.trade.service.RiskControlService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ExchangePreTradeServiceImpl implements ExchangePreTradeService {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int BIZ_TYPE_EXCHANGE_ORDER = 10;

    private final ExchangePositionMapper positionMapper;
    private final ExchangeOrderMapper orderMapper;
    private final ExchangeSecurityMapper securityMapper;
    private final ExchangeShareholderAccountMapper shareholderMapper;
    private final ExchangeRuleService exchangeRuleService;
    private final ExchangeQuoteService exchangeQuoteService;
    private final ExchangeManager exchangeManager;
    private final CustomerService customerService;
    private final CustomerFundAccountService customerFundAccountService;
    private final RiskControlService riskControlService;
    private final SerialService serialService;
    private final BrokerOrderGateway brokerOrderGateway;

    @Value("${sam.exchange.enforce-session:false}")
    private boolean enforceSession;

    @Override
    public List<ExchangePositionRespVO> listPositions(Long customerId, String exchange, String keyword) {
        String normEx = StringUtils.hasText(exchange) ? exchange.trim().toUpperCase() : null;
        String kw = StringUtils.hasText(keyword) ? keyword.trim() : null;
        List<ExchangePositionDO> list = positionMapper.selectList(new LambdaQueryWrapper<ExchangePositionDO>()
                .eq(customerId != null, ExchangePositionDO::getCustomerId, customerId)
                .eq(StringUtils.hasText(normEx), ExchangePositionDO::getExchange, normEx)
                .like(StringUtils.hasText(kw), ExchangePositionDO::getSecurityCode, kw)
                .orderByDesc(ExchangePositionDO::getId));
        if (list.isEmpty()) {
            return Collections.emptyList();
        }
        Map<Long, ExchangeShareholderAccountDO> shMap = shareholderMapper.selectBatchIds(
                        list.stream().map(ExchangePositionDO::getShareholderId).filter(Objects::nonNull).distinct().toList())
                .stream().collect(Collectors.toMap(ExchangeShareholderAccountDO::getId, Function.identity(), (a, b) -> a));
        Map<String, ExchangeSecurityDO> secMap = securityMapper.selectList(new LambdaQueryWrapper<>())
                .stream().collect(Collectors.toMap(
                        s -> s.getExchange() + ":" + s.getSecurityCode(), Function.identity(), (a, b) -> a));
        Map<String, ExchangeQuoteSnapshotDO> quoteMap = exchangeQuoteService.listQuotes(normEx, null)
                .stream().collect(Collectors.toMap(
                        q -> q.getExchange() + ":" + q.getSecurityCode(), Function.identity(), (a, b) -> a));

        List<ExchangePositionRespVO> result = new ArrayList<>(list.size());
        for (ExchangePositionDO p : list) {
            ExchangePositionRespVO vo = new ExchangePositionRespVO();
            vo.setId(p.getId());
            vo.setCustomerId(p.getCustomerId());
            try {
                CustomerDO cust = customerService.getValidCustomer(p.getCustomerId());
                vo.setCustomerName(cust != null ? cust.getName() : null);
            } catch (Exception ignored) {
                vo.setCustomerName(null);
            }
            vo.setShareholderId(p.getShareholderId());
            ExchangeShareholderAccountDO sh = shMap.get(p.getShareholderId());
            vo.setShareholderNo(sh != null ? sh.getShareholderNo() : null);
            vo.setExchange(p.getExchange());
            vo.setSecurityCode(p.getSecurityCode());
            String key = p.getExchange() + ":" + p.getSecurityCode();
            ExchangeSecurityDO sec = secMap.get(key);
            vo.setSecurityName(sec != null ? sec.getSecurityName() : null);
            vo.setTotalQty(p.getTotalQty());
            vo.setAvailableQty(p.getAvailableQty());
            vo.setTodayBoughtQty(p.getTodayBoughtQty());
            vo.setFrozenSellQty(p.getFrozenSellQty());
            vo.setAvgCost(p.getAvgCost());

            ExchangeQuoteSnapshotDO quote = quoteMap.get(key);
            BigDecimal lastPrice = quote != null ? quote.getLastPrice() : (sec != null ? sec.getPrevClose() : null);
            vo.setLastPrice(lastPrice);
            long totalQty = p.getTotalQty() != null ? p.getTotalQty() : 0L;
            if (lastPrice != null && totalQty > 0) {
                long mvFen = MoneyUtil.toFen(lastPrice.multiply(BigDecimal.valueOf(totalQty)));
                vo.setMarketValueFen(mvFen);
                vo.setMarketValueYuan(MoneyUtil.toYuanPlain(mvFen));
                if (p.getAvgCost() != null) {
                    long pnlFen = MoneyUtil.toFen(lastPrice.subtract(p.getAvgCost()).multiply(BigDecimal.valueOf(totalQty)));
                    vo.setUnrealizedPnlFen(pnlFen);
                    vo.setUnrealizedPnlYuan(MoneyUtil.toYuanPlain(pnlFen));
                } else {
                    vo.setUnrealizedPnlFen(0L);
                    vo.setUnrealizedPnlYuan("0.00");
                }
            } else {
                vo.setMarketValueFen(0L);
                vo.setMarketValueYuan("0.00");
                vo.setUnrealizedPnlFen(0L);
                vo.setUnrealizedPnlYuan("0.00");
            }
            vo.setCostMethod(StringUtils.hasText(p.getCostMethod()) ? p.getCostMethod() : "WEIGHTED_AVG");
            long realizedFen = p.getRealizedPnlFen() != null ? p.getRealizedPnlFen() : 0L;
            vo.setRealizedPnlFen(realizedFen);
            vo.setRealizedPnlYuan(MoneyUtil.toYuanPlain(realizedFen));
            long feeFen = p.getTotalFeeFen() != null ? p.getTotalFeeFen() : 0L;
            vo.setTotalFeeFen(feeFen);
            vo.setTotalFeeYuan(MoneyUtil.toYuanPlain(feeFen));
            vo.setOrgCode(p.getOrgCode());
            vo.setBookCode(p.getBookCode());
            result.add(vo);
        }
        return result;
    }

    @Override
    public PageResult<ExchangeOrderDO> getOrderPage(
            String exchange, String side, String status, String keyword, int pageNo, int pageSize) {
        String normEx = StringUtils.hasText(exchange) ? exchange.trim().toUpperCase() : null;
        String normSide = StringUtils.hasText(side) ? side.trim().toUpperCase() : null;
        String normStatus = StringUtils.hasText(status) ? status.trim().toUpperCase() : null;
        String kw = StringUtils.hasText(keyword) ? keyword.trim() : null;
        Page<ExchangeOrderDO> page = orderMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<ExchangeOrderDO>()
                        .eq(StringUtils.hasText(normEx), ExchangeOrderDO::getExchange, normEx)
                        .eq(StringUtils.hasText(normSide), ExchangeOrderDO::getSide, normSide)
                        .eq(StringUtils.hasText(normStatus), ExchangeOrderDO::getStatus, normStatus)
                        .and(StringUtils.hasText(kw), w -> w
                                .like(ExchangeOrderDO::getOrderNo, kw)
                                .or().like(ExchangeOrderDO::getSecurityCode, kw)
                                .or().like(ExchangeOrderDO::getSecurityName, kw))
                        .orderByDesc(ExchangeOrderDO::getId));
        return PageResult.from(page);
    }

    @Override
    public ExchangePreTradeCheckRespVO preCheckOrder(ExchangeOrderReqVO reqVO) {
        String exchange = reqVO.getExchange().trim().toUpperCase();
        String securityCode = reqVO.getSecurityCode().trim();
        String side = reqVO.getSide().trim().toUpperCase();
        String orderType = StringUtils.hasText(reqVO.getOrderType()) ? reqVO.getOrderType().trim().toUpperCase() : "LIMIT";

        ExchangePreTradeCheckRespVO resp = new ExchangePreTradeCheckRespVO();
        resp.setExchange(exchange);
        resp.setSecurityCode(securityCode);
        resp.setSide(side);
        resp.setPrice(reqVO.getPrice());
        resp.setQty(reqVO.getQty());
        List<String> reasons = new ArrayList<>();
        resp.setReasons(reasons);

        if (!"BUY".equals(side) && !"SELL".equals(side)) {
            reasons.add("不支持的买卖方向: " + side);
        }

        CustomerDO customer = null;
        try {
            customer = customerService.getValidCustomer(reqVO.getCustomerId());
        } catch (Exception ex) {
            reasons.add("客户校验失败: " + ex.getMessage());
        }

        ExchangeShareholderAccountDO shareholder = shareholderMapper.selectById(reqVO.getShareholderId());
        if (shareholder == null
                || !Objects.equals(shareholder.getCustomerId(), reqVO.getCustomerId())
                || !exchange.equals(shareholder.getExchange())
                || !Objects.equals(shareholder.getStatus(), 0)
                || !Objects.equals(shareholder.getDesignatedStatus(), 1)) {
            reasons.add(ErrorCodeConstants.SHAREHOLDER_INVALID_FOR_EXCHANGE.getMsg());
        }

        ExchangeSecurityDO security = securityMapper.selectOne(new LambdaQueryWrapper<ExchangeSecurityDO>()
                .eq(ExchangeSecurityDO::getExchange, exchange)
                .eq(ExchangeSecurityDO::getSecurityCode, securityCode)
                .last("LIMIT 1"));
        if (security == null) {
            reasons.add(ErrorCodeConstants.SECURITY_NOT_EXISTS.getMsg());
        } else {
            resp.setSecurityName(security.getSecurityName());
            if (!Objects.equals(security.getStatus(), 0)) {
                reasons.add(ErrorCodeConstants.SECURITY_SUSPENDED_OR_DELISTED.getMsg());
            }
        }

        ExchangeMarketStatusRespVO marketStatus = exchangeRuleService.getMarketStatus(exchange, LocalDateTime.now());
        resp.setSessionOpen(marketStatus.isAllowOrder());
        resp.setSessionCode(marketStatus.getSessionCode());
        resp.setSessionName(marketStatus.getSessionName());
        if (enforceSession && !marketStatus.isAllowOrder()) {
            reasons.add(ErrorCodeConstants.MARKET_SESSION_CLOSED.getMsg()
                    + "（当前时段：" + (marketStatus.getSessionName() != null ? marketStatus.getSessionName() : "非交易时段") + "）");
        }

        if (security != null) {
            ExchangeOrderRuleCheckReqVO ruleReq = new ExchangeOrderRuleCheckReqVO();
            ruleReq.setSecurityId(security.getId());
            ruleReq.setSide(side);
            ruleReq.setPrice(reqVO.getPrice());
            ruleReq.setQuantity(reqVO.getQty().intValue());
            ExchangeOrderRuleCheckRespVO ruleResp = exchangeRuleService.validateOrderRule(ruleReq);
            resp.setUpperLimit(ruleResp.getUpperLimitPrice());
            resp.setLowerLimit(ruleResp.getLowerLimitPrice());
            if (ruleResp.getEstimatedAmountYuan() != null) {
                long estFen = MoneyUtil.toFen(ruleResp.getEstimatedAmountYuan());
                resp.setEstimatedAmountFen(estFen);
                resp.setEstimatedAmountYuan(MoneyUtil.toYuanPlain(estFen));
            }
            if (!ruleResp.isPass() && StringUtils.hasText(ruleResp.getReason())) {
                reasons.add(ruleResp.getReason());
            }
        }

        if (resp.getEstimatedAmountFen() == null && reqVO.getPrice() != null && reqVO.getQty() != null) {
            long estFen = MoneyUtil.toFen(reqVO.getPrice().multiply(BigDecimal.valueOf(reqVO.getQty())));
            resp.setEstimatedAmountFen(estFen);
            resp.setEstimatedAmountYuan(MoneyUtil.toYuanPlain(estFen));
        }

        // 实时行情与价格笼子校核
        ExchangeQuoteSnapshotDO quote = exchangeQuoteService.getQuote(exchange, securityCode);
        if (quote != null) {
            BigDecimal refPrice = "BUY".equals(side)
                    ? (quote.getAsk1Price() != null && quote.getAsk1Price().compareTo(BigDecimal.ZERO) > 0 ? quote.getAsk1Price() : quote.getLastPrice())
                    : (quote.getBid1Price() != null && quote.getBid1Price().compareTo(BigDecimal.ZERO) > 0 ? quote.getBid1Price() : quote.getLastPrice());
            resp.setReferencePrice(refPrice);
            if (security != null && security.getPriceCagePct() != null
                    && security.getPriceCagePct().compareTo(BigDecimal.ZERO) > 0
                    && refPrice != null && refPrice.compareTo(BigDecimal.ZERO) > 0) {
                int scale = security.getTickSize() != null ? Math.max(2, security.getTickSize().scale()) : 2;
                BigDecimal cageUpper = refPrice.multiply(BigDecimal.ONE.add(security.getPriceCagePct()))
                        .setScale(scale, RoundingMode.HALF_UP);
                BigDecimal cageLower = refPrice.multiply(BigDecimal.ONE.subtract(security.getPriceCagePct()))
                        .setScale(scale, RoundingMode.HALF_UP);
                resp.setCageUpper(cageUpper);
                resp.setCageLower(cageLower);
                if ("LIMIT".equals(orderType)
                        && (reqVO.getPrice().compareTo(cageUpper) > 0 || reqVO.getPrice().compareTo(cageLower) < 0)) {
                    reasons.add(ErrorCodeConstants.PRICE_CAGE_VIOLATION.getMsg()
                            + "（基准价 " + refPrice.toPlainString() + "，笼子区间 ["
                            + cageLower.toPlainString() + ", " + cageUpper.toPlainString() + "]）");
                }
            }
        }

        // 盘前验资 / 验券（含 T+1 限制）
        CustomerFundAccountDO fundAcc = null;
        long fundAvailFen = 0L;
        if (customer != null) {
            fundAcc = customerFundAccountService.getPrimaryActiveAccount(reqVO.getCustomerId(), reqVO.getFundAccountId());
            if (fundAcc != null) {
                long bal = fundAcc.getBalance() != null ? fundAcc.getBalance() : 0L;
                long frz = fundAcc.getFrozenBalance() != null ? fundAcc.getFrozenBalance() : 0L;
                fundAvailFen = bal - frz;
                resp.setFundAvailableFen(fundAvailFen);
                resp.setFundAvailableYuan(MoneyUtil.toYuanPlain(fundAvailFen));
            }
        }
        if ("BUY".equals(side)) {
            long needFen = resp.getEstimatedAmountFen() != null ? resp.getEstimatedAmountFen() : 0L;
            if (fundAcc == null || fundAvailFen < needFen) {
                reasons.add(ErrorCodeConstants.FUND_INSUFFICIENT.getMsg());
            }
        } else if ("SELL".equals(side)) {
            ExchangePositionDO pos = positionMapper.selectOne(new LambdaQueryWrapper<ExchangePositionDO>()
                    .eq(ExchangePositionDO::getCustomerId, reqVO.getCustomerId())
                    .eq(ExchangePositionDO::getShareholderId, reqVO.getShareholderId())
                    .eq(ExchangePositionDO::getExchange, exchange)
                    .eq(ExchangePositionDO::getSecurityCode, securityCode)
                    .last("LIMIT 1"));
            long availQty = pos != null && pos.getAvailableQty() != null ? pos.getAvailableQty() : 0L;
            long todayBought = pos != null && pos.getTodayBoughtQty() != null ? pos.getTodayBoughtQty() : 0L;
            resp.setPositionAvailableQty(availQty);
            resp.setPositionTodayBoughtQty(todayBought);
            if (availQty < reqVO.getQty()) {
                reasons.add(ErrorCodeConstants.POSITION_INSUFFICIENT.getMsg()
                        + "（可用 " + availQty + "，当日新买锁定 " + todayBought + "）");
            }
        }

        // 同客户反向挂单自成交拦截
        String oppositeSide = "BUY".equals(side) ? "SELL" : "BUY";
        List<ExchangeOrderDO> activeOpposites = orderMapper.selectList(new LambdaQueryWrapper<ExchangeOrderDO>()
                .eq(ExchangeOrderDO::getCustomerId, reqVO.getCustomerId())
                .eq(ExchangeOrderDO::getExchange, exchange)
                .eq(ExchangeOrderDO::getSecurityCode, securityCode)
                .eq(ExchangeOrderDO::getSide, oppositeSide)
                .in(ExchangeOrderDO::getStatus, "PENDING_NEW", "NEW", "PART_FILLED"));
        boolean washHit = activeOpposites.stream().anyMatch(op -> {
            if (!"LIMIT".equals(orderType) || !"LIMIT".equals(op.getOrderType())) {
                return true;
            }
            if (op.getPrice() == null || reqVO.getPrice() == null) {
                return false;
            }
            return "BUY".equals(side)
                    ? op.getPrice().compareTo(reqVO.getPrice()) <= 0
                    : op.getPrice().compareTo(reqVO.getPrice()) >= 0;
        });
        resp.setWashTradeHit(washHit);
        if (washHit) {
            reasons.add(ErrorCodeConstants.WASH_TRADE_BLOCKED.getMsg());
        }

        // 合规黑名单核验
        RiskRuleVersionDO ruleVersion = riskControlService.getActiveRule(RiskControlService.DEFAULT_RULE_CODE);
        resp.setRuleVersionId(ruleVersion != null ? ruleVersion.getId() : null);
        RiskBlacklistDO blacklist = customer != null ? riskControlService.findActiveBlacklistHit(customer, fundAcc) : null;
        if (blacklist != null) {
            resp.setBlacklistHit(true);
            reasons.add(ErrorCodeConstants.BLACKLIST_BLOCKED.getMsg()
                    + (StringUtils.hasText(blacklist.getReason()) ? "：" + blacklist.getReason() : ""));
        }

        resp.setPassed(reasons.isEmpty());
        resp.setRiskEvidenceJson(buildEvidenceJson(resp, orderType));
        return resp;
    }

    @Override
    public ExchangeOrderDO submitOrder(ExchangeOrderReqVO reqVO) {
        if (StringUtils.hasText(reqVO.getClientReqId())) {
            ExchangeOrderDO existing = orderMapper.selectOne(new LambdaQueryWrapper<ExchangeOrderDO>()
                    .eq(ExchangeOrderDO::getClientReqId, reqVO.getClientReqId().trim())
                    .last("LIMIT 1"));
            if (existing != null) {
                return existing;
            }
        }

        ExchangePreTradeCheckRespVO check = preCheckOrder(reqVO);
        CustomerDO customer = safeGetCustomer(reqVO.getCustomerId());
        RiskRuleVersionDO ruleVersion = riskControlService.getActiveRule(RiskControlService.DEFAULT_RULE_CODE);
        String operator = currentOperator();
        String orgCode = customer != null && StringUtils.hasText(customer.getOrgCode()) ? customer.getOrgCode() : "DEFAULT";

        if (!check.isPassed()) {
            String firstReason = check.getReasons().isEmpty() ? "盘前风控拦截" : check.getReasons().get(0);
            if (customer != null) {
                riskControlService.recordEvidence(
                        BIZ_TYPE_EXCHANGE_ORDER, customer, null, null, null, ruleVersion,
                        "REJECT", check.isBlacklistHit(), firstReason, check.getRiskEvidenceJson(), orgCode, operator);
            }
            if (check.isBlacklistHit()) {
                throw new ServiceException(ErrorCodeConstants.BLACKLIST_BLOCKED.getCode(), firstReason);
            }
            if (check.isWashTradeHit()) {
                throw new ServiceException(ErrorCodeConstants.WASH_TRADE_BLOCKED.getCode(), firstReason);
            }
            throw new ServiceException(ErrorCodeConstants.ORDER_RULE_VIOLATION.getCode(), firstReason);
        }

        String exchange = reqVO.getExchange().trim().toUpperCase();
        String securityCode = reqVO.getSecurityCode().trim();
        String side = reqVO.getSide().trim().toUpperCase();
        String orderType = StringUtils.hasText(reqVO.getOrderType()) ? reqVO.getOrderType().trim().toUpperCase() : "LIMIT";

        ExchangeSecurityDO security = securityMapper.selectOne(new LambdaQueryWrapper<ExchangeSecurityDO>()
                .eq(ExchangeSecurityDO::getExchange, exchange)
                .eq(ExchangeSecurityDO::getSecurityCode, securityCode)
                .last("LIMIT 1"));
        ExchangeShareholderAccountDO shareholder = shareholderMapper.selectById(reqVO.getShareholderId());

        String dateKey = serialService.dateKey("EO");
        String orderNo = dateKey + serialService.nextFormatted(dateKey, 8);

        ExchangeOrderDO order = new ExchangeOrderDO();
        order.setOrderNo(orderNo);
        order.setClientReqId(StringUtils.hasText(reqVO.getClientReqId()) ? reqVO.getClientReqId().trim() : null);
        order.setCustomerId(reqVO.getCustomerId());
        order.setShareholderId(reqVO.getShareholderId());
        order.setExchange(exchange);
        order.setSecurityId(security != null ? security.getId() : null);
        order.setSecurityCode(securityCode);
        order.setSecurityName(check.getSecurityName());
        order.setSide(side);
        order.setOrderType(orderType);
        order.setPrice(reqVO.getPrice());
        order.setQty(reqVO.getQty());
        order.setFilledQty(0L);
        order.setFilledAmountFen(0L);
        order.setStatus("PENDING_NEW");
        order.setRiskEvidenceJson(check.getRiskEvidenceJson());
        order.setTradeDate(LocalDate.now());
        order.setOrgCode(orgCode);
        order.setBookCode(StringUtils.hasText(reqVO.getBookCode())
                ? reqVO.getBookCode().trim()
                : (shareholder != null && StringUtils.hasText(shareholder.getBookCode()) ? shareholder.getBookCode() : "DEFAULT"));
        order.setCreator(operator);
        order.setUpdater(operator);

        ExchangeOrderDO saved;
        try {
            if ("BUY".equals(side)) {
                order.setFrozenAmountFen(check.getEstimatedAmountFen());
                order.setFrozenQty(0L);
                saved = exchangeManager.submitBuyOrderAtomically(order, reqVO.getFundAccountId());
            } else {
                order.setFrozenAmountFen(0L);
                order.setFrozenQty(reqVO.getQty());
                saved = exchangeManager.submitSellOrderAtomically(order, operator);
            }
        } catch (DuplicateKeyException ex) {
            if (StringUtils.hasText(order.getClientReqId())) {
                ExchangeOrderDO existing = orderMapper.selectOne(new LambdaQueryWrapper<ExchangeOrderDO>()
                        .eq(ExchangeOrderDO::getClientReqId, order.getClientReqId())
                        .last("LIMIT 1"));
                if (existing != null) {
                    return existing;
                }
            }
            throw ex;
        }

        if (customer != null) {
            riskControlService.recordEvidence(
                    BIZ_TYPE_EXCHANGE_ORDER, customer, null, saved.getId(), saved.getOrderNo(), ruleVersion,
                    "PASS", false, null, check.getRiskEvidenceJson(), orgCode, operator);
        }

        // 事务外调用券商报盘网关，依据受理结果推进 PENDING_NEW → NEW 或 REJECTED
        BrokerOrderGateway.SubmitResult gwRes = brokerOrderGateway.submitOrder(saved);
        if (gwRes.accepted()) {
            exchangeManager.markOrderBrokerAckAtomically(
                    saved.getId(), gwRes.brokerChannel(), gwRes.brokerOrderId(), gwRes.sentTime(), operator);
            saved.setStatus("NEW");
            saved.setBrokerChannel(gwRes.brokerChannel());
            saved.setBrokerOrderId(gwRes.brokerOrderId());
            saved.setSentTime(gwRes.sentTime());
        } else if (!"GATEWAY_DISCONNECTED".equals(gwRes.rejectReason())) {
            exchangeManager.rejectPendingOrderAtomically(saved.getId(), gwRes.rejectReason(), operator);
            saved.setStatus("REJECTED");
            saved.setRejectReason(gwRes.rejectReason());
            saved.setFrozenAmountFen(0L);
            saved.setFrozenQty(0L);
        }
        return saved;
    }

    @Override
    public void cancelOrder(Long orderId) {
        ExchangeOrderDO order = orderMapper.selectById(orderId);
        if (order == null) {
            throw ErrorCodeConstants.ORDER_NOT_EXISTS.exception();
        }
        if (enforceSession) {
            ExchangeMarketStatusRespVO status = exchangeRuleService.getMarketStatus(order.getExchange(), LocalDateTime.now());
            if (!status.isAllowCancel()) {
                throw ErrorCodeConstants.MARKET_SESSION_CLOSED.exception();
            }
        }
        if ("NEW".equals(order.getStatus()) || "PART_FILLED".equals(order.getStatus())) {
            BrokerOrderGateway.CancelResult cancelRes = brokerOrderGateway.cancelOrder(order);
            if (!cancelRes.accepted()) {
                throw new ServiceException(ErrorCodeConstants.BROKER_GATEWAY_UNAVAILABLE.getCode(),
                        cancelRes.rejectReason() != null ? cancelRes.rejectReason() : ErrorCodeConstants.BROKER_GATEWAY_UNAVAILABLE.getMsg());
            }
        }
        exchangeManager.cancelOrderAtomically(order, currentOperator());
    }

    private CustomerDO safeGetCustomer(Long customerId) {
        try {
            return customerService.getValidCustomer(customerId);
        } catch (Exception ignored) {
            return null;
        }
    }

    private String currentOperator() {
        return SecurityUtils.getUsernameOrSystem();
    }

    private String buildEvidenceJson(ExchangePreTradeCheckRespVO resp, String orderType) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("exchange", resp.getExchange());
        map.put("securityCode", resp.getSecurityCode());
        map.put("side", resp.getSide());
        map.put("orderType", orderType);
        map.put("price", resp.getPrice());
        map.put("qty", resp.getQty());
        map.put("estimatedAmountFen", resp.getEstimatedAmountFen());
        map.put("referencePrice", resp.getReferencePrice());
        map.put("cageLower", resp.getCageLower());
        map.put("cageUpper", resp.getCageUpper());
        map.put("sessionCode", resp.getSessionCode());
        map.put("sessionOpen", resp.isSessionOpen());
        map.put("washTradeHit", resp.isWashTradeHit());
        map.put("blacklistHit", resp.isBlacklistHit());
        map.put("ruleVersionId", resp.getRuleVersionId());
        map.put("passed", resp.isPassed());
        map.put("reasons", resp.getReasons());
        try {
            return JSON.writeValueAsString(map);
        } catch (Exception ex) {
            return "{}";
        }
    }
}
