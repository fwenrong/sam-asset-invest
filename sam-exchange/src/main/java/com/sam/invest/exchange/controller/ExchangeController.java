package com.sam.invest.exchange.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.exchange.broker.BrokerOrderGateway;
import com.sam.invest.exchange.controller.vo.ExchangeCbondReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeCorporateActionSaveReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeEtfOrderReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeEtfPcfSaveReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeExecutionReportReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeMarketSessionSaveReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeMarketStatusRespVO;
import com.sam.invest.exchange.controller.vo.ExchangeOrderReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeOrderRuleCheckReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeOrderRuleCheckRespVO;
import com.sam.invest.exchange.controller.vo.ExchangePositionRespVO;
import com.sam.invest.exchange.controller.vo.ExchangePreTradeCheckRespVO;
import com.sam.invest.exchange.controller.vo.ExchangeSecuritySaveReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeShareholderRespVO;
import com.sam.invest.exchange.controller.vo.ExchangeShareholderSaveReqVO;
import com.sam.invest.exchange.dal.dataobject.ExchangeClearingReconDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeCorporateActionDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeEtfPcfDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeExecutionDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeMarketSessionDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeOrderDO;
import com.sam.invest.exchange.dal.dataobject.ExchangePositionLotDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeQuoteSnapshotDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeSecurityDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeSpecialOrderDO;
import com.sam.invest.exchange.fee.ExchangeFeeCalculator;
import com.sam.invest.exchange.service.ExchangeClearingService;
import com.sam.invest.exchange.service.ExchangeExecutionService;
import com.sam.invest.exchange.service.ExchangePreTradeService;
import com.sam.invest.exchange.service.ExchangeQuoteService;
import com.sam.invest.exchange.service.ExchangeRuleService;
import com.sam.invest.exchange.service.ExchangeSpecialBizService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

@Tag(name = "场内证券主数据与市场规则")
@RestController
@RequestMapping("/exchange")
@RequiredArgsConstructor
public class ExchangeController {

    private final ExchangeRuleService exchangeRuleService;
    private final ExchangeQuoteService exchangeQuoteService;
    private final ExchangePreTradeService exchangePreTradeService;
    private final ExchangeExecutionService exchangeExecutionService;
    private final ExchangeClearingService exchangeClearingService;
    private final ExchangeSpecialBizService exchangeSpecialBizService;

    @Operation(summary = "场内证券主数据分页")
    @SaCheckPermission("exchange:security:query")
    @GetMapping("/security/page")
    public CommonResult<PageResult<ExchangeSecurityDO>> getSecurityPage(
            @RequestParam(value = "exchange", required = false) String exchange,
            @RequestParam(value = "securityType", required = false) String securityType,
            @RequestParam(value = "status", required = false) Integer status,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(exchangeRuleService.getSecurityPage(
                exchange, securityType, status, keyword, pageNo, pageSize));
    }

    @Operation(summary = "新增或编辑场内证券主数据")
    @SaCheckPermission("exchange:security:save")
    @OperLog(module = "场内证券", operation = "保存证券主数据")
    @PostMapping("/security/save")
    public CommonResult<Long> saveSecurity(@Valid @RequestBody ExchangeSecuritySaveReqVO reqVO) {
        return CommonResult.success(exchangeRuleService.saveSecurity(reqVO));
    }

    @Operation(summary = "变更场内证券交易状态（0正常/1停牌/2退市）")
    @SaCheckPermission("exchange:security:save")
    @OperLog(module = "场内证券", operation = "变更证券状态")
    @PutMapping("/security/status")
    public CommonResult<Void> updateSecurityStatus(
            @RequestParam("id") Long id,
            @RequestParam("status") Integer status) {
        exchangeRuleService.updateSecurityStatus(id, status);
        return CommonResult.success();
    }

    @Operation(summary = "试算并校验场内委托价格与数量规则")
    @SaCheckPermission("exchange:security:query")
    @PostMapping("/security/validate-order")
    public CommonResult<ExchangeOrderRuleCheckRespVO> validateOrderRule(
            @Valid @RequestBody ExchangeOrderRuleCheckReqVO reqVO) {
        return CommonResult.success(exchangeRuleService.validateOrderRule(reqVO));
    }

    @Operation(summary = "场内股东账户与交易单元分页")
    @SaCheckPermission("exchange:shareholder:query")
    @GetMapping("/shareholder/page")
    public CommonResult<PageResult<ExchangeShareholderRespVO>> getShareholderPage(
            @RequestParam(value = "exchange", required = false) String exchange,
            @RequestParam(value = "customerId", required = false) Long customerId,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(exchangeRuleService.getShareholderPage(
                exchange, customerId, keyword, pageNo, pageSize));
    }

    @Operation(summary = "新增或编辑场内股东账户")
    @SaCheckPermission("exchange:shareholder:save")
    @OperLog(module = "场内证券", operation = "保存股东账户")
    @PostMapping("/shareholder/save")
    public CommonResult<Long> saveShareholder(@Valid @RequestBody ExchangeShareholderSaveReqVO reqVO) {
        return CommonResult.success(exchangeRuleService.saveShareholder(reqVO));
    }

    @Operation(summary = "变更股东账户状态（0正常/1冻结/2销户）")
    @SaCheckPermission("exchange:shareholder:save")
    @OperLog(module = "场内证券", operation = "变更股东账户状态")
    @PutMapping("/shareholder/status")
    public CommonResult<Void> updateShareholderStatus(
            @RequestParam("id") Long id,
            @RequestParam("status") Integer status) {
        exchangeRuleService.updateShareholderStatus(id, status);
        return CommonResult.success();
    }

    @Operation(summary = "查询交易所盘中时段配置")
    @SaCheckPermission("exchange:session:query")
    @GetMapping("/session/list")
    public CommonResult<List<ExchangeMarketSessionDO>> listSessions(
            @RequestParam(value = "exchange", required = false) String exchange) {
        return CommonResult.success(exchangeRuleService.listSessions(exchange));
    }

    @Operation(summary = "保存交易所盘中时段配置")
    @SaCheckPermission("exchange:session:save")
    @OperLog(module = "场内证券", operation = "保存盘中时段规则")
    @PutMapping("/session/save")
    public CommonResult<Long> saveSession(@Valid @RequestBody ExchangeMarketSessionSaveReqVO reqVO) {
        return CommonResult.success(exchangeRuleService.saveSession(reqVO));
    }

    @Operation(summary = "查询指定交易所盘中实时状态（含集合竞价禁撤判定）")
    @SaCheckPermission("exchange:session:query")
    @GetMapping("/session/status")
    public CommonResult<ExchangeMarketStatusRespVO> getMarketStatus(
            @RequestParam(value = "exchange", defaultValue = "SSE") String exchange,
            @RequestParam(value = "atTime", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime atTime) {
        return CommonResult.success(exchangeRuleService.getMarketStatus(exchange, atTime));
    }

    @Operation(summary = "查询场内实时五档行情快照列表")
    @SaCheckPermission("exchange:quote:query")
    @GetMapping("/quote/list")
    public CommonResult<List<ExchangeQuoteSnapshotDO>> listQuotes(
            @RequestParam(value = "exchange", required = false) String exchange,
            @RequestParam(value = "keyword", required = false) String keyword) {
        return CommonResult.success(exchangeQuoteService.listQuotes(exchange, keyword));
    }

    @Operation(summary = "刷新指定证券实时行情快照")
    @SaCheckPermission("exchange:quote:sync")
    @OperLog(module = "场内行情", operation = "刷新单只证券行情")
    @PostMapping("/quote/refresh")
    public CommonResult<ExchangeQuoteSnapshotDO> refreshQuote(@RequestParam("securityId") Long securityId) {
        return CommonResult.success(exchangeQuoteService.refreshQuote(securityId));
    }

    @Operation(summary = "全市场刷新正常交易证券行情快照")
    @SaCheckPermission("exchange:quote:sync")
    @OperLog(module = "场内行情", operation = "全市场刷新行情")
    @PostMapping("/quote/refresh-all")
    public CommonResult<Integer> refreshAllQuotes() {
        return CommonResult.success(exchangeQuoteService.refreshAllQuotes());
    }

    @Operation(summary = "查询场内证券实时持仓与盯市盈亏")
    @SaCheckPermission("exchange:order:query")
    @GetMapping("/position/list")
    public CommonResult<List<ExchangePositionRespVO>> listPositions(
            @RequestParam(value = "customerId", required = false) Long customerId,
            @RequestParam(value = "exchange", required = false) String exchange,
            @RequestParam(value = "keyword", required = false) String keyword) {
        return CommonResult.success(exchangePreTradeService.listPositions(customerId, exchange, keyword));
    }

    @Operation(summary = "查询场内委托单分页")
    @SaCheckPermission("exchange:order:query")
    @GetMapping("/order/page")
    public CommonResult<PageResult<ExchangeOrderDO>> getOrderPage(
            @RequestParam(value = "exchange", required = false) String exchange,
            @RequestParam(value = "side", required = false) String side,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(exchangePreTradeService.getOrderPage(
                exchange, side, status, keyword, pageNo, pageSize));
    }

    @Operation(summary = "盘前风控试算与合规预检")
    @SaCheckPermission("exchange:order:query")
    @PostMapping("/order/pre-check")
    public CommonResult<ExchangePreTradeCheckRespVO> preCheckOrder(@Valid @RequestBody ExchangeOrderReqVO reqVO) {
        return CommonResult.success(exchangePreTradeService.preCheckOrder(reqVO));
    }

    @Operation(summary = "场内委托下单（盘前风控 + 原子冻资/冻券）")
    @SaCheckPermission("exchange:order:trade")
    @OperLog(module = "场内委托", operation = "提交场内委托")
    @PostMapping("/order/submit")
    public CommonResult<ExchangeOrderDO> submitOrder(@Valid @RequestBody ExchangeOrderReqVO reqVO) {
        return CommonResult.success(exchangePreTradeService.submitOrder(reqVO));
    }

    @Operation(summary = "场内委托撤单（条件守卫 + 解冻资金/持仓）")
    @SaCheckPermission("exchange:order:trade")
    @OperLog(module = "场内委托", operation = "撤销场内委托")
    @PostMapping("/order/cancel")
    public CommonResult<Void> cancelOrder(@RequestParam("orderId") Long orderId) {
        exchangePreTradeService.cancelOrder(orderId);
        return CommonResult.success();
    }

    @Operation(summary = "查询券商报盘通道实时连接状态")
    @SaCheckPermission("exchange:execution:query")
    @GetMapping("/gateway/status")
    public CommonResult<BrokerOrderGateway.GatewayStatus> getGatewayStatus() {
        return CommonResult.success(exchangeExecutionService.getGatewayStatus());
    }

    @Operation(summary = "模拟报盘通道断线")
    @SaCheckPermission("exchange:execution:manage")
    @OperLog(module = "场内报盘", operation = "模拟报盘断线")
    @PostMapping("/gateway/disconnect")
    public CommonResult<BrokerOrderGateway.GatewayStatus> disconnectGateway() {
        return CommonResult.success(exchangeExecutionService.disconnectGateway());
    }

    @Operation(summary = "报盘通道断线重连并补拉未结委托")
    @SaCheckPermission("exchange:execution:manage")
    @OperLog(module = "场内报盘", operation = "报盘通道重连同步")
    @PostMapping("/gateway/reconnect")
    public CommonResult<BrokerOrderGateway.GatewayStatus> reconnectGateway() {
        return CommonResult.success(exchangeExecutionService.reconnectAndSync());
    }

    @Operation(summary = "主动同步未结委托状态与漏推回报")
    @SaCheckPermission("exchange:execution:manage")
    @PostMapping("/execution/sync")
    public CommonResult<Integer> syncOpenOrders() {
        return CommonResult.success(exchangeExecutionService.syncOpenOrders());
    }

    @Operation(summary = "接收成交/撤单/废单回报（幂等与乱序处理）")
    @SaCheckPermission("exchange:execution:manage")
    @OperLog(module = "场内成交回报", operation = "处理成交回报")
    @PostMapping("/execution/report")
    public CommonResult<ExchangeExecutionDO> onExecutionReport(@Valid @RequestBody ExchangeExecutionReportReqVO reqVO) {
        return CommonResult.success(exchangeExecutionService.onExecutionReport(reqVO));
    }

    @Operation(summary = "模拟成交回报（部分成交/全部成交）")
    @SaCheckPermission("exchange:execution:manage")
    @OperLog(module = "场内成交回报", operation = "模拟成交")
    @PostMapping("/execution/simulate-fill")
    public CommonResult<ExchangeExecutionDO> simulateFill(
            @RequestParam("orderId") Long orderId,
            @RequestParam(value = "execQty", required = false) Long execQty,
            @RequestParam(value = "execPrice", required = false) java.math.BigDecimal execPrice) {
        return CommonResult.success(exchangeExecutionService.simulateFill(orderId, execQty, execPrice));
    }

    @Operation(summary = "查询场内成交回报明细分页")
    @SaCheckPermission("exchange:execution:query")
    @GetMapping("/execution/page")
    public CommonResult<PageResult<ExchangeExecutionDO>> getExecutionPage(
            @RequestParam(value = "exchange", required = false) String exchange,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(exchangeExecutionService.getExecutionPage(exchange, keyword, pageNo, pageSize));
    }

    @Operation(summary = "场内交易税费试算（佣金/印花税/过户费/经手费/证管费）")
    @SaCheckPermission("exchange:clearing:query")
    @GetMapping("/clearing/fee-calc")
    public CommonResult<ExchangeFeeCalculator.FeeBreakdown> calculateFee(
            @RequestParam(value = "exchange", defaultValue = "SSE") String exchange,
            @RequestParam(value = "securityType", defaultValue = "STOCK") String securityType,
            @RequestParam(value = "side", defaultValue = "BUY") String side,
            @RequestParam("price") java.math.BigDecimal price,
            @RequestParam("qty") Long qty) {
        return CommonResult.success(exchangeClearingService.calculateFee(exchange, securityType, side, price, qty));
    }

    @Operation(summary = "切换场内持仓成本核算方法（WEIGHTED_AVG / FIFO）")
    @SaCheckPermission("exchange:clearing:manage")
    @OperLog(module = "场内清算", operation = "切换持仓成本法")
    @PutMapping("/position/cost-method")
    public CommonResult<Void> switchCostMethod(
            @RequestParam("positionId") Long positionId,
            @RequestParam("costMethod") String costMethod) {
        exchangeClearingService.switchCostMethod(positionId, costMethod);
        return CommonResult.success();
    }

    @Operation(summary = "查询持仓 FIFO 成本批次明细")
    @SaCheckPermission("exchange:clearing:query")
    @GetMapping("/position/lots")
    public CommonResult<List<ExchangePositionLotDO>> listPositionLots(@RequestParam("positionId") Long positionId) {
        return CommonResult.success(exchangeClearingService.listPositionLots(positionId));
    }

    @Operation(summary = "执行场内日终 T+1 解冻与中登/券商交收轧差零差异对账")
    @SaCheckPermission("exchange:clearing:manage")
    @OperLog(module = "场内清算", operation = "日终T+1交收对账")
    @PostMapping("/clearing/run-eod")
    public CommonResult<ExchangeClearingReconDO> runEodClearingAndRecon(
            @RequestParam(value = "tradeDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) java.time.LocalDate tradeDate,
            @RequestParam(value = "exchange", defaultValue = "SSE") String exchange,
            @RequestParam(value = "brokerNetCashYuan", required = false) java.math.BigDecimal brokerNetCashYuan,
            @RequestParam(value = "brokerExecCount", required = false) Integer brokerExecCount) {
        return CommonResult.success(exchangeClearingService.runEodClearingAndRecon(
                tradeDate, exchange, brokerNetCashYuan, brokerExecCount));
    }

    @Operation(summary = "查询场内日终交收对账记录分页")
    @SaCheckPermission("exchange:clearing:query")
    @GetMapping("/clearing/recon-page")
    public CommonResult<PageResult<ExchangeClearingReconDO>> getReconPage(
            @RequestParam(value = "exchange", required = false) String exchange,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(exchangeClearingService.getReconPage(exchange, pageNo, pageSize));
    }

    @Operation(summary = "新增公司行动公告（除权除息/派息/送转/配股）")
    @SaCheckPermission("exchange:corporate:manage")
    @OperLog(module = "场内公司行动", operation = "发布公司行动")
    @PostMapping("/corporate/save")
    public CommonResult<ExchangeCorporateActionDO> saveCorporateAction(@Valid @RequestBody ExchangeCorporateActionSaveReqVO reqVO) {
        return CommonResult.success(exchangeSpecialBizService.saveCorporateAction(reqVO));
    }

    @Operation(summary = "查询公司行动列表")
    @SaCheckPermission("exchange:corporate:query")
    @GetMapping("/corporate/list")
    public CommonResult<List<ExchangeCorporateActionDO>> listCorporateActions(
            @RequestParam(value = "exchange", required = false) String exchange,
            @RequestParam(value = "securityCode", required = false) String securityCode) {
        return CommonResult.success(exchangeSpecialBizService.listCorporateActions(exchange, securityCode));
    }

    @Operation(summary = "执行公司行动（XD/XR 除权除息、红利差异化个税、送转配股）")
    @SaCheckPermission("exchange:corporate:manage")
    @OperLog(module = "场内公司行动", operation = "执行公司行动")
    @PostMapping("/corporate/execute")
    public CommonResult<ExchangeCorporateActionDO> executeCorporateAction(@RequestParam("actionId") Long actionId) {
        return CommonResult.success(exchangeSpecialBizService.executeCorporateAction(actionId));
    }

    @Operation(summary = "保存每日 ETF PCF 清单")
    @SaCheckPermission("exchange:corporate:manage")
    @OperLog(module = "ETF一级市场", operation = "发布PCF清单")
    @PostMapping("/etf/pcf/save")
    public CommonResult<ExchangeEtfPcfDO> saveEtfPcf(@Valid @RequestBody ExchangeEtfPcfSaveReqVO reqVO) {
        return CommonResult.success(exchangeSpecialBizService.saveEtfPcf(reqVO));
    }

    @Operation(summary = "查询 ETF PCF 清单列表")
    @SaCheckPermission("exchange:corporate:query")
    @GetMapping("/etf/pcf/list")
    public CommonResult<List<ExchangeEtfPcfDO>> listEtfPcfs(
            @RequestParam(value = "exchange", required = false) String exchange,
            @RequestParam(value = "etfCode", required = false) String etfCode) {
        return CommonResult.success(exchangeSpecialBizService.listEtfPcfs(exchange, etfCode));
    }

    @Operation(summary = "ETF 一级市场实物申购/赎回（含现金替代多退少补）")
    @SaCheckPermission("exchange:corporate:manage")
    @OperLog(module = "ETF一级市场", operation = "ETF实物申赎")
    @PostMapping("/etf/order")
    public CommonResult<ExchangeSpecialOrderDO> submitEtfOrder(@Valid @RequestBody ExchangeEtfOrderReqVO reqVO) {
        return CommonResult.success(exchangeSpecialBizService.submitEtfCreationOrRedemption(reqVO));
    }

    @Operation(summary = "可转债特色业务申报（转股/回售/强赎提醒/到期兑付）")
    @SaCheckPermission("exchange:corporate:manage")
    @OperLog(module = "可转债业务", operation = "提交可转债申报")
    @PostMapping("/cbond/action")
    public CommonResult<ExchangeSpecialOrderDO> submitCbondAction(@Valid @RequestBody ExchangeCbondReqVO reqVO) {
        return CommonResult.success(exchangeSpecialBizService.submitCbondAction(reqVO));
    }

    @Operation(summary = "查询 ETF 申赎与可转债特色业务申报记录")
    @SaCheckPermission("exchange:corporate:query")
    @GetMapping("/special/list")
    public CommonResult<List<ExchangeSpecialOrderDO>> listSpecialOrders(
            @RequestParam(value = "bizCategory", required = false) String bizCategory,
            @RequestParam(value = "exchange", required = false) String exchange) {
        return CommonResult.success(exchangeSpecialBizService.listSpecialOrders(bizCategory, exchange));
    }
}
