package com.sam.invest.settlement.controller.gateway;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.settlement.controller.gateway.vo.BankGatewayChannelSaveReqVO;
import com.sam.invest.settlement.controller.gateway.vo.GatewayManualCallbackReqVO;
import com.sam.invest.settlement.dal.dataobject.BankCardVerifyLogDO;
import com.sam.invest.settlement.dal.dataobject.BankGatewayChannelDO;
import com.sam.invest.settlement.dal.dataobject.BankGatewayTxnDO;
import com.sam.invest.settlement.service.SettlementService;
import com.sam.invest.settlement.service.gateway.BankGatewayService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 多银行资金网关控制器：通道路由管理、异步流水查证、仿真与HMAC签名Webhook回调。
 */
@Tag(name = "资金网关")
@RestController
@RequestMapping("/settlement/gateway")
@RequiredArgsConstructor
public class BankGatewayController {

    private final BankGatewayService gatewayService;
    private final SettlementService settlementService;

    @Operation(summary = "查询资金网关通道列表（供清算与客户充提通道选择）")
    @SaCheckPermission("settle:query")
    @GetMapping("/channels")
    public CommonResult<List<BankGatewayChannelDO>> listChannels() {
        return CommonResult.success(gatewayService.listChannels());
    }

    @Operation(summary = "查询客户充提可选网关通道（复用客户查询权限）")
    @SaCheckPermission("customer:query")
    @GetMapping("/customer-channels")
    public CommonResult<List<BankGatewayChannelDO>> listCustomerChannels() {
        return CommonResult.success(gatewayService.listChannels());
    }

    @Operation(summary = "更新资金网关通道配置（启停/同步异步模式/端点/优先级）")
    @SaCheckPermission("settle:gateway:config")
    @OperLog(module = "资金清算", operation = "配置网关通道")
    @PutMapping("/channels")
    public CommonResult<BankGatewayChannelDO> updateChannel(@Valid @RequestBody BankGatewayChannelSaveReqVO reqVO) {
        return CommonResult.success(gatewayService.updateChannel(reqVO));
    }

    @Operation(summary = "资金网关流水台账分页")
    @SaCheckPermission("settle:query")
    @GetMapping("/txns")
    public CommonResult<PageResult<BankGatewayTxnDO>> getTxnPage(
            @RequestParam(value = "bizType", required = false) String bizType,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "channelCode", required = false) String channelCode,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(gatewayService.getTxnPage(bizType, status, channelCode, keyword, pageNo, pageSize));
    }

    @Operation(summary = "查询银行卡四要素认证审计记录")
    @SaCheckPermission("customer:query")
    @GetMapping("/verify-logs")
    public CommonResult<List<BankCardVerifyLogDO>> getVerifyLogs(
            @RequestParam(value = "fundAccountId", required = false) Long fundAccountId,
            @RequestParam(value = "limit", defaultValue = "20") int limit) {
        return CommonResult.success(gatewayService.listVerifyLogs(fundAccountId, limit));
    }

    @Operation(summary = "发起指定网关通道返款划款")
    @SaCheckPermission("settle:confirm")
    @OperLog(module = "资金清算", operation = "网关执行返款划款")
    @PostMapping("/bill/transfer/{billId}")
    public CommonResult<Void> gatewayTransfer(
            @PathVariable("billId") Long billId,
            @RequestParam(value = "channelCode", required = false) String channelCode) {
        settlementService.executeTransfer(billId, channelCode);
        return CommonResult.success();
    }

    @Operation(summary = "发起申购银行代扣（支持同步即时与异步PROCESSING）")
    @SaCheckPermission("settle:confirm")
    @OperLog(module = "资金清算", operation = "网关发起申购代扣")
    @PostMapping("/bill/withhold/{billId}")
    public CommonResult<Void> gatewayWithhold(
            @PathVariable("billId") Long billId,
            @RequestParam(value = "channelCode", required = false) String channelCode) {
        settlementService.executeWithhold(billId, channelCode);
        return CommonResult.success();
    }

    @Operation(summary = "主动查证在途 PROCESSING 网关流水")
    @SaCheckPermission("settle:confirm")
    @OperLog(module = "资金清算", operation = "主动查证网关在途流水")
    @PostMapping("/poll")
    public CommonResult<Map<String, Object>> pollProcessing(
            @RequestParam(value = "channelCode", required = false) String channelCode,
            @RequestParam(value = "limit", defaultValue = "50") int limit) {
        return CommonResult.success(gatewayService.pollProcessingTransactions(channelCode, limit));
    }

    @Operation(summary = "运营台受控触发仿真异步结果（成功到账 / 退票回退）")
    @SaCheckPermission("settle:confirm")
    @OperLog(module = "资金清算", operation = "触发仿真网关异步结果")
    @PostMapping("/manual-callback")
    public CommonResult<Map<String, Object>> manualCallback(@Valid @RequestBody GatewayManualCallbackReqVO reqVO) {
        return CommonResult.success(gatewayService.manualTriggerCallback(
                reqVO.getGatewayTxnNo(), reqVO.getStatus(), reqVO.getFailReason()));
    }

    @Operation(summary = "外部银行/三方通道异步 Webhook 回调（强制 HMAC-SHA256 / RSA2 签名与防重放校验）")
    @PostMapping("/callback/{channelCode}")
    public CommonResult<Map<String, Object>> externalWebhook(
            @PathVariable("channelCode") String channelCode,
            @RequestHeader(value = "X-Sam-Timestamp", required = false) String timestamp,
            @RequestHeader(value = "X-Sam-Signature", required = false) String signature,
            @RequestHeader(value = "X-Sam-Nonce", required = false) String nonce,
            @RequestBody String rawBody) {
        return CommonResult.success(gatewayService.handleWebhookCallback(channelCode, timestamp, signature, nonce, rawBody));
    }

    @Operation(summary = "主动从外部直联银行通道拉取对账单并自动触发三方勾兑")
    @SaCheckPermission("settle:flow")
    @OperLog(module = "资金清算", operation = "直联拉取银行对账单")
    @PostMapping("/statements/pull")
    public CommonResult<Map<String, Object>> pullStatements(
            @RequestParam("channelCode") String channelCode,
            @RequestParam(value = "statementDate", required = false)
            @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE)
            java.time.LocalDate statementDate) {
        return CommonResult.success(gatewayService.pullChannelStatements(
                channelCode, statementDate, com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "检查资金通道密钥与直联就绪状态")
    @SaCheckPermission("settle:query")
    @GetMapping("/readiness")
    public CommonResult<Map<String, Object>> inspectReadiness(@RequestParam("channelCode") String channelCode) {
        return CommonResult.success(gatewayService.inspectChannelReadiness(channelCode));
    }

    @Operation(summary = "执行银行/三方通道协议、密钥与证书联调自检")
    @SaCheckPermission("settle:gateway:config")
    @OperLog(module = "资金清算", operation = "通道联调体检")
    @PostMapping("/probe")
    public CommonResult<Map<String, Object>> probeChannel(@RequestParam("channelCode") String channelCode) {
        return CommonResult.success(gatewayService.probeChannelConnectivity(channelCode));
    }
}
