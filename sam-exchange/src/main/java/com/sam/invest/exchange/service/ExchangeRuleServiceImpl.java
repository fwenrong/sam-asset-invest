package com.sam.invest.exchange.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.service.CustomerService;
import com.sam.invest.exchange.controller.vo.ExchangeMarketSessionSaveReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeMarketStatusRespVO;
import com.sam.invest.exchange.controller.vo.ExchangeOrderRuleCheckReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeOrderRuleCheckRespVO;
import com.sam.invest.exchange.controller.vo.ExchangeSecuritySaveReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeShareholderRespVO;
import com.sam.invest.exchange.controller.vo.ExchangeShareholderSaveReqVO;
import com.sam.invest.exchange.dal.dataobject.ExchangeMarketSessionDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeSecurityDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeShareholderAccountDO;
import com.sam.invest.exchange.dal.mysql.ExchangeMarketSessionMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeSecurityMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeShareholderAccountMapper;
import com.sam.invest.exchange.enums.ErrorCodeConstants;
import com.sam.invest.exchange.service.manager.ExchangeManager;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.system.util.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ExchangeRuleServiceImpl implements ExchangeRuleService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final ExchangeSecurityMapper securityMapper;
    private final ExchangeShareholderAccountMapper shareholderMapper;
    private final ExchangeMarketSessionMapper sessionMapper;
    private final ExchangeManager exchangeManager;
    private final CustomerService customerService;
    private final TradeCalendarService tradeCalendarService;

    @Override
    public PageResult<ExchangeSecurityDO> getSecurityPage(
            String exchange, String securityType, Integer status, String keyword, int pageNo, int pageSize) {
        LambdaQueryWrapper<ExchangeSecurityDO> qw = new LambdaQueryWrapper<ExchangeSecurityDO>()
                .eq(StringUtils.hasText(exchange), ExchangeSecurityDO::getExchange, exchange == null ? null : exchange.trim().toUpperCase())
                .eq(StringUtils.hasText(securityType), ExchangeSecurityDO::getSecurityType, securityType == null ? null : securityType.trim().toUpperCase())
                .eq(status != null, ExchangeSecurityDO::getStatus, status)
                .and(StringUtils.hasText(keyword), w -> w
                        .like(ExchangeSecurityDO::getSecurityCode, keyword.trim())
                        .or().like(ExchangeSecurityDO::getSecurityName, keyword.trim()))
                .orderByAsc(ExchangeSecurityDO::getExchange, ExchangeSecurityDO::getSecurityCode);
        Page<ExchangeSecurityDO> p = securityMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        return PageResult.from(p);
    }

    @Override
    public Long saveSecurity(ExchangeSecuritySaveReqVO reqVO) {
        String ex = reqVO.getExchange().trim().toUpperCase();
        String code = reqVO.getSecurityCode().trim().toUpperCase();
        ExchangeSecurityDO dup = securityMapper.selectOne(new LambdaQueryWrapper<ExchangeSecurityDO>()
                .eq(ExchangeSecurityDO::getExchange, ex)
                .eq(ExchangeSecurityDO::getSecurityCode, code));
        if (dup != null && !dup.getId().equals(reqVO.getId())) {
            throw ErrorCodeConstants.SECURITY_CODE_DUPLICATE.exception();
        }
        ExchangeSecurityDO entity = reqVO.getId() != null ? securityMapper.selectById(reqVO.getId()) : new ExchangeSecurityDO();
        if (reqVO.getId() != null && entity == null) {
            throw ErrorCodeConstants.SECURITY_NOT_EXISTS.exception();
        }
        String op = SecurityUtils.getUsernameOrSystem();
        entity.setExchange(ex);
        entity.setSecurityCode(code);
        entity.setSecurityName(reqVO.getSecurityName().trim());
        entity.setSecurityType(reqVO.getSecurityType().trim().toUpperCase());
        entity.setBoard(StringUtils.hasText(reqVO.getBoard()) ? reqVO.getBoard().trim().toUpperCase() : "MAIN");
        entity.setCurrency(StringUtils.hasText(reqVO.getCurrency()) ? reqVO.getCurrency().trim().toUpperCase() : "CNY");
        entity.setSettlementCycle(reqVO.getSettlementCycle() != null ? reqVO.getSettlementCycle() : 1);
        entity.setPriceLimitPct(reqVO.getPriceLimitPct());
        entity.setPriceCagePct(reqVO.getPriceCagePct() != null ? reqVO.getPriceCagePct() : new BigDecimal("0.0200"));
        entity.setTickSize(reqVO.getTickSize());
        entity.setBuyLotSize(reqVO.getBuyLotSize());
        entity.setSellLotSize(reqVO.getSellLotSize());
        entity.setMaxSingleQty(reqVO.getMaxSingleQty() != null ? reqVO.getMaxSingleQty() : 1000000);
        entity.setPrevClose(reqVO.getPrevClose());
        entity.setStatus(reqVO.getStatus() != null ? reqVO.getStatus() : 0);
        entity.setListDate(reqVO.getListDate());
        entity.setOrgCode(StringUtils.hasText(reqVO.getOrgCode()) ? reqVO.getOrgCode().trim().toUpperCase() : "HQ");
        entity.setBookCode(StringUtils.hasText(reqVO.getBookCode()) ? reqVO.getBookCode().trim().toUpperCase() : "BOOK-HQ");
        entity.setRemark(reqVO.getRemark());
        if (entity.getId() == null) {
            entity.setCreator(op);
        }
        entity.setUpdater(op);
        return exchangeManager.saveSecurityAtomically(entity);
    }

    @Override
    public void updateSecurityStatus(Long id, Integer status) {
        exchangeManager.updateSecurityStatusAtomically(id, status, SecurityUtils.getUsernameOrSystem());
    }

    @Override
    public ExchangeOrderRuleCheckRespVO validateOrderRule(ExchangeOrderRuleCheckReqVO reqVO) {
        ExchangeSecurityDO sec = securityMapper.selectById(reqVO.getSecurityId());
        if (sec == null) {
            throw ErrorCodeConstants.SECURITY_NOT_EXISTS.exception();
        }
        BigDecimal tick = sec.getTickSize() != null && sec.getTickSize().compareTo(BigDecimal.ZERO) > 0
                ? sec.getTickSize() : new BigDecimal("0.01");
        int scale = Math.max(0, tick.stripTrailingZeros().scale());

        BigDecimal upper = null;
        BigDecimal lower = null;
        if (sec.getPrevClose() != null && sec.getPrevClose().compareTo(BigDecimal.ZERO) > 0
                && sec.getPriceLimitPct() != null && sec.getPriceLimitPct().compareTo(BigDecimal.ZERO) > 0) {
            upper = roundToTick(sec.getPrevClose().multiply(BigDecimal.ONE.add(sec.getPriceLimitPct())), tick, scale);
            lower = roundToTick(sec.getPrevClose().multiply(BigDecimal.ONE.subtract(sec.getPriceLimitPct())), tick, scale);
            if (lower.compareTo(tick) < 0) {
                lower = tick;
            }
        }

        BigDecimal price = reqVO.getPrice();
        BigDecimal estimated = price.multiply(BigDecimal.valueOf(reqVO.getQuantity())).setScale(2, RoundingMode.HALF_UP);

        if (!Integer.valueOf(0).equals(sec.getStatus())) {
            return new ExchangeOrderRuleCheckRespVO(false, "证券当前处于停牌或退市状态，不可申报", upper, lower, estimated);
        }
        if (price.remainder(tick).compareTo(BigDecimal.ZERO) != 0) {
            return new ExchangeOrderRuleCheckRespVO(false,
                    "申报价格必须为最小变动价位 " + tick.stripTrailingZeros().toPlainString() + " 的整数倍",
                    upper, lower, estimated);
        }
        if (upper != null && price.compareTo(upper) > 0) {
            return new ExchangeOrderRuleCheckRespVO(false, "申报价格高于涨停价 " + upper.toPlainString(), upper, lower, estimated);
        }
        if (lower != null && price.compareTo(lower) < 0) {
            return new ExchangeOrderRuleCheckRespVO(false, "申报价格低于跌停价 " + lower.toPlainString(), upper, lower, estimated);
        }

        int qty = reqVO.getQuantity();
        int maxQty = sec.getMaxSingleQty() != null ? sec.getMaxSingleQty() : 1000000;
        if (qty > maxQty) {
            return new ExchangeOrderRuleCheckRespVO(false, "申报数量超过单笔上限 " + maxQty, upper, lower, estimated);
        }

        String side = reqVO.getSide().trim().toUpperCase();
        if ("BUY".equals(side)) {
            int buyLot = sec.getBuyLotSize() != null && sec.getBuyLotSize() > 0 ? sec.getBuyLotSize() : 100;
            if (qty % buyLot != 0) {
                return new ExchangeOrderRuleCheckRespVO(false,
                        "买入数量必须为最小申报单位 " + buyLot + " 的整数倍", upper, lower, estimated);
            }
        } else if ("SELL".equals(side)) {
            int sellLot = sec.getSellLotSize() != null && sec.getSellLotSize() > 0 ? sec.getSellLotSize() : 1;
            if (qty % sellLot != 0) {
                return new ExchangeOrderRuleCheckRespVO(false,
                        "卖出数量必须为最小递增单位 " + sellLot + " 的整数倍", upper, lower, estimated);
            }
        } else {
            return new ExchangeOrderRuleCheckRespVO(false, "买卖方向只能为 BUY 或 SELL", upper, lower, estimated);
        }

        return new ExchangeOrderRuleCheckRespVO(true, "符合证券交易价格与数量申报规则", upper, lower, estimated);
    }

    private BigDecimal roundToTick(BigDecimal raw, BigDecimal tick, int scale) {
        BigDecimal steps = raw.divide(tick, 0, RoundingMode.HALF_UP);
        return steps.multiply(tick).setScale(scale, RoundingMode.HALF_UP);
    }

    @Override
    public PageResult<ExchangeShareholderRespVO> getShareholderPage(
            String exchange, Long customerId, String keyword, int pageNo, int pageSize) {
        LambdaQueryWrapper<ExchangeShareholderAccountDO> qw = new LambdaQueryWrapper<ExchangeShareholderAccountDO>()
                .eq(StringUtils.hasText(exchange), ExchangeShareholderAccountDO::getExchange, exchange == null ? null : exchange.trim().toUpperCase())
                .eq(customerId != null, ExchangeShareholderAccountDO::getCustomerId, customerId)
                .and(StringUtils.hasText(keyword), w -> w
                        .like(ExchangeShareholderAccountDO::getShareholderNo, keyword.trim())
                        .or().like(ExchangeShareholderAccountDO::getPbuCode, keyword.trim()))
                .orderByDesc(ExchangeShareholderAccountDO::getId);
        Page<ExchangeShareholderAccountDO> p = shareholderMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        List<ExchangeShareholderAccountDO> records = p.getRecords();
        if (records.isEmpty()) {
            return PageResult.of(p.getTotal(), Collections.emptyList());
        }
        List<Long> custIds = records.stream().map(ExchangeShareholderAccountDO::getCustomerId).distinct().toList();
        Map<Long, CustomerDO> custMap = customerService.getCustomerListByIds(custIds).stream()
                .collect(Collectors.toMap(CustomerDO::getId, Function.identity(), (a, b) -> a));

        List<ExchangeShareholderRespVO> vos = records.stream().map(r -> {
            ExchangeShareholderRespVO vo = new ExchangeShareholderRespVO();
            vo.setId(r.getId());
            vo.setCustomerId(r.getCustomerId());
            CustomerDO c = custMap.get(r.getCustomerId());
            vo.setCustomerNo(c != null ? c.getCustomerNo() : null);
            vo.setCustomerName(c != null ? c.getName() : null);
            vo.setExchange(r.getExchange());
            vo.setShareholderNo(r.getShareholderNo());
            vo.setPbuCode(r.getPbuCode());
            vo.setDesignatedStatus(r.getDesignatedStatus());
            vo.setStatus(r.getStatus());
            vo.setOrgCode(r.getOrgCode());
            vo.setBookCode(r.getBookCode());
            vo.setRemark(r.getRemark());
            vo.setCreateTime(r.getCreateTime());
            return vo;
        }).toList();
        return PageResult.of(p.getTotal(), vos);
    }

    @Override
    public Long saveShareholder(ExchangeShareholderSaveReqVO reqVO) {
        customerService.getValidCustomer(reqVO.getCustomerId());
        String ex = reqVO.getExchange().trim().toUpperCase();
        String shNo = reqVO.getShareholderNo().trim().toUpperCase();
        ExchangeShareholderAccountDO dup = shareholderMapper.selectOne(new LambdaQueryWrapper<ExchangeShareholderAccountDO>()
                .eq(ExchangeShareholderAccountDO::getExchange, ex)
                .eq(ExchangeShareholderAccountDO::getShareholderNo, shNo));
        if (dup != null && !dup.getId().equals(reqVO.getId())) {
            throw ErrorCodeConstants.SHAREHOLDER_NO_DUPLICATE.exception();
        }
        ExchangeShareholderAccountDO entity = reqVO.getId() != null
                ? shareholderMapper.selectById(reqVO.getId()) : new ExchangeShareholderAccountDO();
        if (reqVO.getId() != null && entity == null) {
            throw ErrorCodeConstants.SHAREHOLDER_NOT_EXISTS.exception();
        }
        String op = SecurityUtils.getUsernameOrSystem();
        entity.setCustomerId(reqVO.getCustomerId());
        entity.setExchange(ex);
        entity.setShareholderNo(shNo);
        entity.setPbuCode(reqVO.getPbuCode().trim().toUpperCase());
        entity.setDesignatedStatus(reqVO.getDesignatedStatus() != null ? reqVO.getDesignatedStatus() : 1);
        entity.setStatus(reqVO.getStatus() != null ? reqVO.getStatus() : 0);
        entity.setOrgCode(StringUtils.hasText(reqVO.getOrgCode()) ? reqVO.getOrgCode().trim().toUpperCase() : "HQ");
        entity.setBookCode(StringUtils.hasText(reqVO.getBookCode()) ? reqVO.getBookCode().trim().toUpperCase() : "BOOK-HQ");
        entity.setRemark(reqVO.getRemark());
        if (entity.getId() == null) {
            entity.setCreator(op);
        }
        entity.setUpdater(op);
        return exchangeManager.saveShareholderAtomically(entity);
    }

    @Override
    public void updateShareholderStatus(Long id, Integer status) {
        exchangeManager.updateShareholderStatusAtomically(id, status, SecurityUtils.getUsernameOrSystem());
    }

    @Override
    public List<ExchangeMarketSessionDO> listSessions(String exchange) {
        return sessionMapper.selectList(new LambdaQueryWrapper<ExchangeMarketSessionDO>()
                .eq(StringUtils.hasText(exchange), ExchangeMarketSessionDO::getExchange, exchange == null ? null : exchange.trim().toUpperCase())
                .orderByAsc(ExchangeMarketSessionDO::getExchange, ExchangeMarketSessionDO::getSortOrder));
    }

    @Override
    public Long saveSession(ExchangeMarketSessionSaveReqVO reqVO) {
        String ex = reqVO.getExchange().trim().toUpperCase();
        String code = reqVO.getSessionCode().trim().toUpperCase();
        ExchangeMarketSessionDO dup = sessionMapper.selectOne(new LambdaQueryWrapper<ExchangeMarketSessionDO>()
                .eq(ExchangeMarketSessionDO::getExchange, ex)
                .eq(ExchangeMarketSessionDO::getSessionCode, code));
        if (dup != null && !dup.getId().equals(reqVO.getId())) {
            throw ErrorCodeConstants.SESSION_CODE_DUPLICATE.exception();
        }
        ExchangeMarketSessionDO entity = reqVO.getId() != null
                ? sessionMapper.selectById(reqVO.getId()) : new ExchangeMarketSessionDO();
        if (reqVO.getId() != null && entity == null) {
            throw ErrorCodeConstants.SESSION_NOT_EXISTS.exception();
        }
        String op = SecurityUtils.getUsernameOrSystem();
        entity.setExchange(ex);
        entity.setSessionCode(code);
        entity.setSessionName(reqVO.getSessionName().trim());
        entity.setStartTime(reqVO.getStartTime().trim());
        entity.setEndTime(reqVO.getEndTime().trim());
        entity.setAllowOrder(reqVO.getAllowOrder() != null ? reqVO.getAllowOrder() : 1);
        entity.setAllowCancel(reqVO.getAllowCancel() != null ? reqVO.getAllowCancel() : 1);
        entity.setSortOrder(reqVO.getSortOrder() != null ? reqVO.getSortOrder() : 1);
        entity.setEnabled(reqVO.getEnabled() != null ? reqVO.getEnabled() : 1);
        entity.setRemark(reqVO.getRemark());
        if (entity.getId() == null) {
            entity.setCreator(op);
        }
        entity.setUpdater(op);
        return exchangeManager.saveSessionAtomically(entity);
    }

    @Override
    public ExchangeMarketStatusRespVO getMarketStatus(String exchange, LocalDateTime atTime) {
        String ex = StringUtils.hasText(exchange) ? exchange.trim().toUpperCase() : "SSE";
        LocalDateTime target = atTime != null ? atTime : LocalDateTime.now();
        LocalDate date = target.toLocalDate();
        LocalTime time = target.toLocalTime();
        String timeStr = time.format(TIME_FMT);

        boolean tradingDay = tradeCalendarService.isTradingDay(date);
        if (!tradingDay) {
            return new ExchangeMarketStatusRespVO(ex, date.toString(), timeStr, false,
                    "HOLIDAY_CLOSED", "非交易日休市", false, false);
        }

        List<ExchangeMarketSessionDO> sessions = sessionMapper.selectList(new LambdaQueryWrapper<ExchangeMarketSessionDO>()
                .eq(ExchangeMarketSessionDO::getExchange, ex)
                .eq(ExchangeMarketSessionDO::getEnabled, 1)
                .orderByAsc(ExchangeMarketSessionDO::getSortOrder));
        for (ExchangeMarketSessionDO s : sessions) {
            LocalTime start = LocalTime.parse(s.getStartTime(), TIME_FMT);
            LocalTime end = LocalTime.parse(s.getEndTime(), TIME_FMT);
            if (!time.isBefore(start) && time.isBefore(end)) {
                return new ExchangeMarketStatusRespVO(
                        ex, date.toString(), timeStr, true,
                        s.getSessionCode(), s.getSessionName(),
                        Integer.valueOf(1).equals(s.getAllowOrder()),
                        Integer.valueOf(1).equals(s.getAllowCancel()));
            }
        }
        return new ExchangeMarketStatusRespVO(ex, date.toString(), timeStr, true,
                "NON_TRADING_TIME", "非交易时段休市", false, false);
    }
}
