package com.sam.invest.ta.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageParam;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.system.controller.approval.vo.ApprovalSubmitReqVO;
import com.sam.invest.system.dal.dataobject.ApprovalRequestDO;
import com.sam.invest.system.enums.ApprovalActionType;
import com.sam.invest.system.service.ApprovalService;
import com.sam.invest.ta.dal.dataobject.EodBatchLogDO;
import com.sam.invest.ta.dal.dataobject.HugeRedeemDecisionDO;
import com.sam.invest.ta.dal.dataobject.MoneyFundAccrualDO;
import com.sam.invest.ta.dal.dataobject.OfdExchangeLogDO;
import com.sam.invest.ta.dal.dataobject.ProductFeeAccrualDO;
import com.sam.invest.ta.dal.dataobject.ShareLedgerEntryDO;
import com.sam.invest.ta.dal.dataobject.TaConfirmDO;
import com.sam.invest.ta.service.EodBatchService;
import com.sam.invest.ta.service.OfdExchangeService;
import com.sam.invest.ta.service.OfdSftpService;
import com.sam.invest.ta.service.TaService;
import com.sam.invest.ta.service.ofd.OfdFixedCodec;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@Tag(name = "份额确认登记（TA）")
@RestController
@RequestMapping("/ta")
@RequiredArgsConstructor
public class TaController {

    private final TaService taService;
    private final EodBatchService eodBatchService;
    private final OfdExchangeService ofdExchangeService;
    private final OfdSftpService ofdSftpService;
    private final ApprovalService approvalService;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Operation(summary = "T+1 批量确认登记")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "批量确认登记")
    @PostMapping("/batch-confirm")
    public CommonResult<Map<String, Integer>> batchConfirm() {
        return CommonResult.success(taService.batchConfirm(
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "单笔份额确认")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "单笔份额确认")
    @PostMapping("/confirm")
    public CommonResult<TaConfirmDO> confirmOrder(@RequestParam("orderId") Long orderId) {
        return CommonResult.success(taService.confirmOrder(orderId,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "申购份额登记")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "申购份额登记")
    @PostMapping("/register")
    public CommonResult<TaConfirmDO> registerPurchase(@RequestParam("orderId") Long orderId) {
        return CommonResult.success(taService.registerPurchase(orderId,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "基金转换份额确认")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "基金转换确认")
    @PostMapping("/switch/confirm")
    public CommonResult<TaConfirmDO> confirmSwitch(@RequestParam("switchId") Long switchId) {
        return CommonResult.success(taService.confirmSwitch(switchId,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "日终核对（台账重算 vs 持仓表）")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "日终核对")
    @PostMapping("/daily-check")
    public CommonResult<List<Map<String, Object>>> dailyCheck() {
        return CommonResult.success(taService.dailyCheck());
    }

    @Operation(summary = "确认记录分页")
    @SaCheckPermission("ta:query")
    @GetMapping("/confirm/page")
    public CommonResult<PageResult<TaConfirmDO>> getConfirmPage(
            @RequestParam(value = "customerId", required = false) Long customerId,
            @RequestParam(value = "productId", required = false) Long productId,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(taService.getConfirmPage(customerId, productId, pageNo, pageSize));
    }

    @Operation(summary = "份额台账分页")
    @SaCheckPermission("ta:query")
    @GetMapping("/ledger/page")
    public CommonResult<PageResult<ShareLedgerEntryDO>> getLedgerPage(PageParam pageParam,
            @RequestParam(value = "bizType", required = false) Integer bizType) {
        return CommonResult.success(taService.getLedgerPage(pageParam, bizType));
    }

    @Operation(summary = "今日汇总")
    @SaCheckPermission("ta:query")
    @GetMapping("/today-summary")
    public CommonResult<Map<String, Object>> getTodaySummary() {
        return CommonResult.success(taService.getTodaySummary());
    }

    @Operation(summary = "募集期产品成立折算（按面值 1.0000 + 认购期利息折算全部已缴款认购单并激活产品）")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "募集基金成立折算")
    @PostMapping("/ipo/establish")
    public CommonResult<Map<String, Object>> establishIpo(
            @RequestParam("productId") Long productId,
            @RequestParam(value = "establishDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate establishDate) {
        return CommonResult.success(taService.establishIpo(productId, establishDate,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "募集进度与最低成立门槛检查汇总")
    @SaCheckPermission("product:query")
    @GetMapping("/ipo/raise-summary")
    public CommonResult<Map<String, Object>> getRaiseSummary(@RequestParam("productId") Long productId) {
        return CommonResult.success(taService.getRaiseSummary(productId));
    }

    @Operation(summary = "募集失败自动退款（未缴款自动撤单解冻、已缴款本息原路退回资金账户并置为募集失败）")
    @SaCheckPermission(value = {"ta:confirm", "product:save"}, mode = SaMode.OR)
    @OperLog(module = "份额登记", operation = "募集失败自动退款")
    @PostMapping("/ipo/fail")
    public CommonResult<Map<String, Object>> failIpo(
            @RequestParam("productId") Long productId,
            @RequestParam(value = "reason", required = false) String reason,
            @RequestParam(value = "refundDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate refundDate) {
        return CommonResult.success(taService.failIpoAndRefund(productId, reason, refundDate,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "发起产品清盘冻结（置为清算中 status=2、禁止新交易并自动撤销待缴款/待确认单）")
    @SaCheckPermission(value = {"product:save", "ta:confirm"}, mode = SaMode.OR)
    @OperLog(module = "产品管理", operation = "发起产品清盘冻结")
    @PostMapping("/liquidation/initiate")
    public CommonResult<Map<String, Object>> initiateLiquidation(
            @RequestParam("productId") Long productId,
            @RequestParam(value = "liquidateDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate liquidateDate,
            @RequestParam(value = "reason", required = false) String reason) {
        return CommonResult.success(taService.initiateLiquidation(productId, liquidateDate, reason,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "产品清盘资产结算试算预览（校验在途订单、统计持有人数与预计返款额）")
    @SaCheckPermission(value = {"product:query", "ta:query"}, mode = SaMode.OR)
    @GetMapping("/liquidation/preview")
    public CommonResult<Map<String, Object>> previewLiquidation(
            @RequestParam("productId") Long productId,
            @RequestParam(value = "liquidateNav", required = false) BigDecimal liquidateNav) {
        return CommonResult.success(taService.previewLiquidation(productId, liquidateNav));
    }

    @Operation(summary = "提交产品清盘结算双人复核工单（PRODUCT_LIQUIDATE）")
    @SaCheckPermission(value = {"product:save", "ta:confirm"}, mode = SaMode.OR)
    @OperLog(module = "份额登记", operation = "提交产品清盘复核")
    @PostMapping("/liquidation/submit")
    public CommonResult<ApprovalRequestDO> submitLiquidationApproval(@RequestBody Map<String, Object> body) {
        ApprovalSubmitReqVO req = new ApprovalSubmitReqVO();
        req.setActionType(ApprovalActionType.PRODUCT_LIQUIDATE);
        req.setReason(body.get("reason") != null && !String.valueOf(body.get("reason")).isBlank()
                ? String.valueOf(body.get("reason")) : "申请执行产品清盘全额资产返还");
        try {
            req.setPayloadJson(jsonMapper.writeValueAsString(body));
        } catch (Exception ex) {
            throw new com.sam.invest.common.exception.ServiceException(400, "清盘复核参数序列化失败");
        }
        return CommonResult.success(approvalService.submit(req));
    }

    @Operation(summary = "执行产品清盘资产结算（受双人复核严格策略保护）")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "执行产品清盘结算")
    @PostMapping("/liquidation/execute")
    public CommonResult<Map<String, Object>> executeLiquidation(
            @RequestParam("productId") Long productId,
            @RequestParam(value = "liquidateDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate liquidateDate,
            @RequestParam(value = "liquidateNav", required = false) BigDecimal liquidateNav) {
        String op = com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem();
        return CommonResult.success(taService.executeLiquidation(
                productId, liquidateDate, liquidateNav, null, op, op));
    }

    @Operation(summary = "巨额赎回触发检测")
    @SaCheckPermission("ta:query")
    @GetMapping("/huge-redeem/check")
    public CommonResult<Map<String, Object>> checkHugeRedeem(
            @RequestParam("productId") Long productId,
            @RequestParam(value = "tradeDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate tradeDate) {
        return CommonResult.success(taService.checkHugeRedeem(productId, tradeDate));
    }

    @Operation(summary = "巨额赎回处置（DEFER 顺延 / PRORATA 按比例确认 / CANCEL 撤销）")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "巨额赎回处置")
    @PostMapping("/huge-redeem/process")
    public CommonResult<HugeRedeemDecisionDO> processHugeRedeem(
            @RequestParam("productId") Long productId,
            @RequestParam(value = "tradeDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate tradeDate,
            @RequestParam(value = "policy", required = false) String policy) {
        return CommonResult.success(taService.processHugeRedeem(productId, tradeDate, policy,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "巨额赎回决策记录分页")
    @SaCheckPermission("ta:query")
    @GetMapping("/huge-redeem/page")
    public CommonResult<PageResult<HugeRedeemDecisionDO>> getHugeRedeemPage(
            @RequestParam(value = "productId", required = false) Long productId,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(taService.getHugeRedeemPage(productId, pageNo, pageSize));
    }

    @Operation(summary = "货币基金每日万份收益结转")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "货币基金收益结转")
    @PostMapping("/money-fund/settle-yield")
    public CommonResult<Map<String, Object>> settleMoneyFundYield(
            @RequestParam("productId") Long productId,
            @RequestParam(value = "yieldDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate yieldDate,
            @RequestParam("profit10k") BigDecimal profit10k,
            @RequestParam(value = "annualized7d", required = false) BigDecimal annualized7d) {
        return CommonResult.success(taService.settleMoneyFundYield(productId, yieldDate, profit10k, annualized7d,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "货币基金每日计提未付收益（挂入未付收益余额，待月末或全额赎回结转）")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "货基未付收益计提")
    @PostMapping("/money-fund/accrue-unpaid")
    public CommonResult<Map<String, Object>> accrueMoneyFundUnpaidYield(
            @RequestParam("productId") Long productId,
            @RequestParam(value = "yieldDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate yieldDate,
            @RequestParam("profit10k") BigDecimal profit10k,
            @RequestParam(value = "annualized7d", required = false) BigDecimal annualized7d) {
        return CommonResult.success(taService.accrueMoneyFundUnpaidYield(productId, yieldDate, profit10k, annualized7d,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "货币基金月度自动结转未付收益为份额")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "货基月度收益结转")
    @PostMapping("/money-fund/carry-monthly")
    public CommonResult<Map<String, Object>> carryForwardMoneyFundMonthly(
            @RequestParam("productId") Long productId,
            @RequestParam(value = "carryDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate carryDate) {
        return CommonResult.success(taService.carryForwardMoneyFundMonthly(productId, carryDate,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "货币基金每日收益结转明细分页")
    @SaCheckPermission("ta:query")
    @GetMapping("/money-fund/accruals")
    public CommonResult<PageResult<MoneyFundAccrualDO>> getMoneyFundAccrualPage(
            @RequestParam(value = "productId", required = false) Long productId,
            @RequestParam(value = "customerId", required = false) Long customerId,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(taService.getMoneyFundAccrualPage(productId, customerId, pageNo, pageSize));
    }

    @Operation(summary = "交易冲正/红冲调账（对已确认记录生成红冲分录并原子回退/补回持仓）")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "交易红冲调账")
    @PostMapping("/confirm/reverse")
    public CommonResult<TaConfirmDO> reverseConfirm(
            @RequestParam("confirmId") Long confirmId,
            @RequestParam("reason") String reason,
            @RequestParam(value = "refundCash", defaultValue = "true") boolean refundCash) {
        return CommonResult.success(taService.reverseConfirm(confirmId, reason, refundCash,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "人工错账调账（直接增减份额并保持份额台账与持仓零差量）")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "人工错账调账")
    @PostMapping("/ledger/adjust")
    public CommonResult<TaConfirmDO> manualAdjustLedger(@RequestBody Map<String, Object> body) {
        Long customerId = Long.valueOf(String.valueOf(body.get("customerId")));
        Long productId = Long.valueOf(String.valueOf(body.get("productId")));
        BigDecimal deltaShares = new BigDecimal(String.valueOf(body.get("deltaShares")));
        Long deltaAmountFen = body.get("deltaAmountFen") != null ? Long.valueOf(String.valueOf(body.get("deltaAmountFen"))) : null;
        BigDecimal nav = body.get("nav") != null ? new BigDecimal(String.valueOf(body.get("nav"))) : null;
        String reason = body.get("reason") != null ? String.valueOf(body.get("reason")) : "人工调账";
        return CommonResult.success(taService.manualAdjustLedger(customerId, productId, deltaShares,
                deltaAmountFen, nav, reason, com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "产品管理费/托管费/销售服务费日计提执行")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "产品费用日计提")
    @PostMapping("/fee-accrual/run")
    public CommonResult<Map<String, Object>> accrueFees(
            @RequestParam(value = "accrualDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate accrualDate,
            @RequestParam(value = "productId", required = false) Long productId) {
        return CommonResult.success(taService.accrueProductFees(accrualDate, productId,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "按月/季汇总未划付产品费用并生成划款清算单（ACCRUED -> PAYING）")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "汇总生成产品费用划款单")
    @PostMapping("/fee-accrual/settle")
    public CommonResult<Map<String, Object>> settleFees(
            @RequestParam(value = "productId", required = false) Long productId,
            @RequestParam(value = "periodType", defaultValue = "MONTH") String periodType,
            @RequestParam(value = "periodValue", required = false) String periodValue,
            @RequestParam(value = "startDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam(value = "endDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        return CommonResult.success(taService.settleProductFees(productId, periodType, periodValue,
                startDate, endDate, com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "产品费用日计提台账分页")
    @SaCheckPermission("ta:query")
    @GetMapping("/fee-accrual/page")
    public CommonResult<PageResult<ProductFeeAccrualDO>> getFeeAccrualPage(
            @RequestParam(value = "productId", required = false) Long productId,
            @RequestParam(value = "accrualDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate accrualDate,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(taService.getFeeAccrualPage(productId, accrualDate, pageNo, pageSize));
    }

    @Operation(summary = "日终批处理执行单步调度")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "日终批处理", operation = "执行单步批处理")
    @PostMapping("/eod/run-step")
    public CommonResult<EodBatchLogDO> runEodStep(
            @RequestParam("stepCode") String stepCode,
            @RequestParam(value = "bizDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate bizDate,
            @RequestParam(value = "timeoutHours", required = false) Integer timeoutHours) {
        return CommonResult.success(eodBatchService.runStep(stepCode, bizDate, timeoutHours, "MANUAL",
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "一键执行日终批处理全链路")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "日终批处理", operation = "一键日终批处理")
    @PostMapping("/eod/run-full")
    public CommonResult<Map<String, Object>> runFullEod(
            @RequestParam(value = "bizDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate bizDate,
            @RequestParam(value = "timeoutHours", required = false) Integer timeoutHours) {
        return CommonResult.success(eodBatchService.runFullEod(bizDate, timeoutHours, "MANUAL",
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "日终批处理执行日志分页")
    @SaCheckPermission("ta:query")
    @GetMapping("/eod/logs")
    public CommonResult<PageResult<EodBatchLogDO>> getEodLogs(
            @RequestParam(value = "bizDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate bizDate,
            @RequestParam(value = "stepCode", required = false) String stepCode,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(eodBatchService.getLogPage(bizDate, stepCode, pageNo, pageSize));
    }

    @Operation(summary = "导出中登 OFD 01 申赎申请报盘文件（支持 PIPE / FIXED_GBK）")
    @SaCheckPermission("ta:query")
    @OperLog(module = "份额登记", operation = "导出OFD申请报盘")
    @PostMapping("/ofd/export-apply")
    public CommonResult<Map<String, Object>> exportApplyOfd(
            @RequestParam(value = "tradeDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate tradeDate,
            @RequestParam(value = "format", defaultValue = "PIPE") String format) {
        return CommonResult.success(ofdExchangeService.exportApplyOfd(tradeDate, format,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "导出中登 OFD 02 份额确认回盘文件（支持 PIPE / FIXED_GBK）")
    @SaCheckPermission("ta:query")
    @OperLog(module = "份额登记", operation = "导出OFD确认回盘")
    @PostMapping("/ofd/export-confirm")
    public CommonResult<Map<String, Object>> exportConfirmOfd(
            @RequestParam(value = "confirmDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate confirmDate,
            @RequestParam(value = "format", defaultValue = "PIPE") String format) {
        return CommonResult.success(ofdExchangeService.exportConfirmOfd(confirmDate, format,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "导入外接 TA 确认回盘 OFD 02 文件并完成确认与校验")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "导入OFD确认回盘")
    @PostMapping("/ofd/import-confirm")
    public CommonResult<Map<String, Object>> importConfirmOfd(@RequestBody Map<String, String> body) {
        return CommonResult.success(ofdExchangeService.importConfirmOfd(
                body.get("fileName"), body.get("content"),
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "OFD 报盘交换记录分页")
    @SaCheckPermission("ta:query")
    @GetMapping("/ofd/logs")
    public CommonResult<PageResult<OfdExchangeLogDO>> getOfdLogs(
            @RequestParam(value = "fileType", required = false) String fileType,
            @RequestParam(value = "direction", required = false) String direction,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(ofdExchangeService.getLogPage(fileType, direction, pageNo, pageSize));
    }

    @Operation(summary = "导出中登 OFD 03 分红登记报盘文件（支持 PIPE / FIXED_GBK）")
    @SaCheckPermission("ta:query")
    @OperLog(module = "份额登记", operation = "导出OFD分红报盘")
    @PostMapping("/ofd/export-dividend")
    public CommonResult<Map<String, Object>> exportDividendOfd(
            @RequestParam(value = "dividendDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dividendDate,
            @RequestParam(value = "productId", required = false) Long productId,
            @RequestParam(value = "format", defaultValue = "PIPE") String format) {
        return CommonResult.success(ofdExchangeService.exportDividendOfd(dividendDate, productId, format,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "导入外接 TA OFD 04 持仓对账报盘并核对份额差异")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "导入OFD持仓对账")
    @PostMapping("/ofd/reconcile-holding")
    public CommonResult<Map<String, Object>> reconcileHoldingOfd(@RequestBody Map<String, String> body) {
        return CommonResult.success(ofdExchangeService.reconcileHoldingOfd(
                body.get("fileName"), body.get("content"),
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "导出中登 OFD A1 账户申请报盘（开户/销户/资料修改）")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "导出OFD账户申请报盘")
    @PostMapping("/ofd/account/export")
    public CommonResult<Map<String, Object>> exportAccountOfd(
            @RequestParam(value = "actionType", defaultValue = "OPEN") String actionType,
            @RequestParam(value = "bizDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate bizDate,
            @RequestParam(value = "format", defaultValue = "FIXED_GBK") String format) {
        return CommonResult.success(ofdExchangeService.exportAccountOfd(actionType, bizDate, format,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "导入中登 OFD A2 账户确认回盘并同步客户中登基金账号")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "导入OFD账户确认回盘")
    @PostMapping("/ofd/account/import")
    public CommonResult<Map<String, Object>> importAccountConfirmOfd(@RequestBody Map<String, String> body) {
        return CommonResult.success(ofdExchangeService.importAccountConfirmOfd(
                body.get("fileName"), body.get("content"), "MANUAL",
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "导出中登 OFD 05 基金净值参数报盘")
    @SaCheckPermission("ta:query")
    @OperLog(module = "份额登记", operation = "导出OFD净值参数")
    @PostMapping("/ofd/nav/export")
    public CommonResult<Map<String, Object>> exportNavParamOfd(
            @RequestParam(value = "navDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate navDate,
            @RequestParam(value = "format", defaultValue = "FIXED_GBK") String format) {
        return CommonResult.success(ofdExchangeService.exportNavParamOfd(navDate, format,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "导入中登 OFD 05 基金净值参数报盘（正式净值入库）")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "导入OFD净值参数")
    @PostMapping("/ofd/nav/import")
    public CommonResult<Map<String, Object>> importNavParamOfd(@RequestBody Map<String, String> body) {
        return CommonResult.success(ofdExchangeService.importNavParamOfd(
                body.get("fileName"), body.get("content"), "MANUAL",
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "导出中登 OFD 06 基金分红参数报盘")
    @SaCheckPermission("ta:query")
    @OperLog(module = "份额登记", operation = "导出OFD分红参数")
    @PostMapping("/ofd/dividend-param/export")
    public CommonResult<Map<String, Object>> exportDividendParamOfd(
            @RequestParam(value = "bizDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate bizDate,
            @RequestParam(value = "productId", required = false) Long productId,
            @RequestParam(value = "format", defaultValue = "FIXED_GBK") String format) {
        return CommonResult.success(ofdExchangeService.exportDividendParamOfd(bizDate, productId, format,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "导入中登 OFD 06 基金分红参数报盘")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "导入OFD分红参数")
    @PostMapping("/ofd/dividend-param/import")
    public CommonResult<Map<String, Object>> importDividendParamOfd(@RequestBody Map<String, String> body) {
        return CommonResult.success(ofdExchangeService.importDividendParamOfd(
                body.get("fileName"), body.get("content"), "MANUAL",
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "生成中登 OFDINDEX 索引文件")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "生成OFDINDEX索引")
    @PostMapping("/ofd/index/build")
    public CommonResult<Map<String, Object>> buildOfdIndex(@RequestBody Map<String, Object> body) {
        LocalDate bizDate = body.get("bizDate") != null
                ? LocalDate.parse(String.valueOf(body.get("bizDate"))) : LocalDate.now();
        String format = body.get("format") != null
                ? String.valueOf(body.get("format")) : OfdFixedCodec.FORMAT_FIXED_GBK;
        List<OfdFixedCodec.IndexEntry> entries = new java.util.ArrayList<>();
        Object rawEntries = body.get("entries");
        if (rawEntries instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m) {
                    entries.add(new OfdFixedCodec.IndexEntry(
                            String.valueOf(m.get("fileName")),
                            String.valueOf(m.get("fileType")),
                            m.get("recordCount") instanceof Number n ? n.intValue() : 0,
                            m.get("fileSizeBytes") instanceof Number n ? n.longValue() : 0L,
                            m.get("checksum16") != null ? String.valueOf(m.get("checksum16")) : ""
                    ));
                }
            }
        }
        return CommonResult.success(ofdExchangeService.exportOfdIndex(bizDate, entries, format, "MANUAL",
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "查询中登 OFD SFTP / 前置机自动收发通道状态")
    @SaCheckPermission("ta:query")
    @GetMapping("/ofd/sftp/status")
    public CommonResult<Map<String, Object>> getOfdSftpStatus() {
        return CommonResult.success(ofdSftpService.getSftpStatus());
    }

    @Operation(summary = "立即通过 SFTP / 前置机推送今日 OFD 申请报盘与 OFDINDEX 索引")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "SFTP推送OFD报盘")
    @PostMapping("/ofd/sftp/push")
    public CommonResult<Map<String, Object>> pushOfdSftp(
            @RequestParam(value = "bizDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate bizDate,
            @RequestParam(value = "format", required = false) String format,
            @RequestParam(value = "includeA1", defaultValue = "true") boolean includeA1,
            @RequestParam(value = "include01", defaultValue = "true") boolean include01,
            @RequestParam(value = "include03", defaultValue = "true") boolean include03) {
        return CommonResult.success(ofdSftpService.pushDailyBatch(bizDate, includeA1, include01, include03, format,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "立即扫描 SFTP / 前置机接收目录并自动校验索引导入回盘")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "SFTP拉取导入OFD回盘")
    @PostMapping("/ofd/sftp/pull")
    public CommonResult<Map<String, Object>> pullOfdSftp() {
        return CommonResult.success(ofdSftpService.pullAndProcess(
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "向外部 TA 接口发送 OFD 01 申请报盘并联动回盘联调")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "联调发送OFD申请报盘")
    @PostMapping("/ofd/dispatch")
    public CommonResult<Map<String, Object>> dispatchApplyOfd(
            @RequestParam(value = "tradeDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate tradeDate,
            @RequestParam(value = "endpoint", required = false) String endpoint) {
        return CommonResult.success(ofdExchangeService.dispatchApplyToExternalTa(tradeDate, endpoint,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "正式净值更正试算预览")
    @SaCheckPermission("ta:query")
    @GetMapping("/nav/correct/preview")
    public CommonResult<Map<String, Object>> previewNavCorrection(
            @RequestParam("productId") Long productId,
            @RequestParam("navDate") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate navDate,
            @RequestParam("newNav") BigDecimal newNav) {
        return CommonResult.success(taService.previewNavCorrection(productId, navDate, newNav));
    }

    @Operation(summary = "正式净值更正台账分页")
    @SaCheckPermission("ta:query")
    @GetMapping("/nav/corrections")
    public CommonResult<PageResult<com.sam.invest.ta.dal.dataobject.ProductNavCorrectionDO>> getNavCorrections(
            @RequestParam(value = "productId", required = false) Long productId,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(taService.getNavCorrectionPage(productId, pageNo, pageSize));
    }
}
