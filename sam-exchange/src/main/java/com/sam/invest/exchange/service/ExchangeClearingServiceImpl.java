package com.sam.invest.exchange.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.exchange.dal.dataobject.ExchangeClearingReconDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeExecutionDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeOrderDO;
import com.sam.invest.exchange.dal.dataobject.ExchangePositionDO;
import com.sam.invest.exchange.dal.dataobject.ExchangePositionLotDO;
import com.sam.invest.exchange.dal.mysql.ExchangeClearingReconMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeExecutionMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeOrderMapper;
import com.sam.invest.exchange.dal.mysql.ExchangePositionLotMapper;
import com.sam.invest.exchange.dal.mysql.ExchangePositionMapper;
import com.sam.invest.exchange.enums.ErrorCodeConstants;
import com.sam.invest.exchange.fee.ExchangeFeeCalculator;
import com.sam.invest.exchange.service.manager.ExchangeManager;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.system.util.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class ExchangeClearingServiceImpl implements ExchangeClearingService {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ExchangeFeeCalculator feeCalculator;
    private final ExchangePositionMapper positionMapper;
    private final ExchangePositionLotMapper lotMapper;
    private final ExchangeOrderMapper orderMapper;
    private final ExchangeExecutionMapper executionMapper;
    private final ExchangeClearingReconMapper reconMapper;
    private final ExchangeManager exchangeManager;
    private final TradeCalendarService tradeCalendarService;

    @Override
    public ExchangeFeeCalculator.FeeBreakdown calculateFee(
            String exchange, String securityType, String side, BigDecimal price, Long qty) {
        return feeCalculator.calculate(exchange, securityType, side, price, qty != null ? qty : 0L);
    }

    @Override
    public void switchCostMethod(Long positionId, String costMethod) {
        String norm = costMethod != null ? costMethod.trim().toUpperCase() : "";
        if (!"WEIGHTED_AVG".equals(norm) && !"FIFO".equals(norm)) {
            throw ErrorCodeConstants.COST_METHOD_INVALID.exception();
        }
        exchangeManager.switchPositionCostMethodAtomically(positionId, norm, SecurityUtils.getUsernameOrSystem());
    }

    @Override
    public List<ExchangePositionLotDO> listPositionLots(Long positionId) {
        ExchangePositionDO pos = positionMapper.selectById(positionId);
        if (pos == null) {
            throw ErrorCodeConstants.POSITION_NOT_EXISTS.exception();
        }
        return lotMapper.selectList(new LambdaQueryWrapper<ExchangePositionLotDO>()
                .eq(ExchangePositionLotDO::getCustomerId, pos.getCustomerId())
                .eq(ExchangePositionLotDO::getShareholderId, pos.getShareholderId())
                .eq(ExchangePositionLotDO::getExchange, pos.getExchange())
                .eq(ExchangePositionLotDO::getSecurityCode, pos.getSecurityCode())
                .orderByAsc(ExchangePositionLotDO::getId));
    }

    @Override
    public ExchangeClearingReconDO runEodClearingAndRecon(
            LocalDate tradeDate, String exchange, BigDecimal brokerNetCashYuan, Integer brokerExecCount) {
        LocalDate bizDate = tradeDate != null ? tradeDate : LocalDate.now();
        String normEx = StringUtils.hasText(exchange) ? exchange.trim().toUpperCase() : "SSE";
        LocalDate settleDate;
        try {
            settleDate = tradeCalendarService.addTradingDays(bizDate, 1);
        } catch (Exception ignored) {
            settleDate = bizDate.plusDays(1);
        }

        // 1. T+1 冻结持仓日终释放（today_bought_qty -> available_qty）
        String operator = SecurityUtils.getUsernameOrSystem();
        int releasedCount = exchangeManager.releaseTPlusOnePositionsAtomically(normEx, operator);

        // 2. 汇总当日成交回报与委托轧差净额
        LocalDateTime start = bizDate.atStartOfDay();
        LocalDateTime end = bizDate.atTime(LocalTime.MAX);
        List<ExchangeExecutionDO> execs = executionMapper.selectList(new LambdaQueryWrapper<ExchangeExecutionDO>()
                .eq(ExchangeExecutionDO::getExchange, normEx)
                .eq(ExchangeExecutionDO::getExecType, "TRADE")
                .ge(ExchangeExecutionDO::getExecTime, start)
                .le(ExchangeExecutionDO::getExecTime, end));
        long orderCount = orderMapper.selectCount(new LambdaQueryWrapper<ExchangeOrderDO>()
                .eq(ExchangeOrderDO::getExchange, normEx)
                .eq(ExchangeOrderDO::getTradeDate, bizDate));

        long buyAmtFen = 0L;
        long sellAmtFen = 0L;
        long totalFeeFen = 0L;
        for (ExchangeExecutionDO e : execs) {
            long amt = e.getExecAmountFen() != null ? e.getExecAmountFen() : 0L;
            long fee = e.getTotalFeeFen() != null ? e.getTotalFeeFen() : 0L;
            if ("BUY".equalsIgnoreCase(e.getSide())) {
                buyAmtFen += amt;
            } else if ("SELL".equalsIgnoreCase(e.getSide())) {
                sellAmtFen += amt;
            }
            totalFeeFen += fee;
        }
        long netCashFen = sellAmtFen - buyAmtFen - totalFeeFen;
        long brokerNetCashFen = brokerNetCashYuan != null ? MoneyUtil.toFen(brokerNetCashYuan) : netCashFen;
        int sysExecCount = execs.size();
        int brkExecCount = brokerExecCount != null ? brokerExecCount : sysExecCount;
        long diffFen = netCashFen - brokerNetCashFen;
        boolean matched = (diffFen == 0L) && (sysExecCount == brkExecCount);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("releasedPositionCount", releasedCount);
        detail.put("buyAmountFen", buyAmtFen);
        detail.put("sellAmountFen", sellAmtFen);
        detail.put("totalFeeFen", totalFeeFen);
        detail.put("netCashFen", netCashFen);
        detail.put("brokerNetCashFen", brokerNetCashFen);
        detail.put("diffFen", diffFen);
        detail.put("execCount", sysExecCount);
        detail.put("brokerExecCount", brkExecCount);

        ExchangeClearingReconDO recon = new ExchangeClearingReconDO();
        recon.setTradeDate(bizDate);
        recon.setSettleDate(settleDate);
        recon.setExchange(normEx);
        recon.setBrokerChannel("MOCK_STEP");
        recon.setBuyAmountFen(buyAmtFen);
        recon.setSellAmountFen(sellAmtFen);
        recon.setTotalFeeFen(totalFeeFen);
        recon.setNetCashFen(netCashFen);
        recon.setBrokerNetCashFen(brokerNetCashFen);
        recon.setDiffFen(diffFen);
        recon.setOrderCount((int) orderCount);
        recon.setExecCount(sysExecCount);
        recon.setBrokerExecCount(brkExecCount);
        recon.setReconStatus(matched ? "MATCHED" : "MISMATCH");
        recon.setTPlusOneReleased(1);
        try {
            recon.setDetailJson(JSON.writeValueAsString(detail));
        } catch (Exception ignored) {
            recon.setDetailJson("{}");
        }
        recon.setRemark(matched
                ? "日终 T+1 担保交收零差异校验通过，释放 T+1 持仓 " + releasedCount + " 条"
                : "存在交收对账差异：" + MoneyUtil.toYuanPlain(diffFen) + " 元 / 笔数差 " + (sysExecCount - brkExecCount));
        recon.setCreator(operator);
        recon.setUpdater(operator);

        return exchangeManager.saveClearingReconAtomically(recon);
    }

    @Override
    public PageResult<ExchangeClearingReconDO> getReconPage(String exchange, int pageNo, int pageSize) {
        String normEx = StringUtils.hasText(exchange) ? exchange.trim().toUpperCase() : null;
        Page<ExchangeClearingReconDO> page = reconMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<ExchangeClearingReconDO>()
                        .eq(StringUtils.hasText(normEx), ExchangeClearingReconDO::getExchange, normEx)
                        .orderByDesc(ExchangeClearingReconDO::getTradeDate, ExchangeClearingReconDO::getId));
        return PageResult.from(page);
    }
}
