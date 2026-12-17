package com.sam.invest.settlement.service.gateway;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.settlement.controller.gateway.vo.BankGatewayChannelSaveReqVO;
import com.sam.invest.settlement.dal.dataobject.BankCardVerifyLogDO;
import com.sam.invest.settlement.dal.dataobject.BankGatewayChannelDO;
import com.sam.invest.settlement.dal.dataobject.BankGatewayTxnDO;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;

import java.util.List;
import java.util.Map;

/**
 * 多银行资金网关核心服务。
 */
public interface BankGatewayService {

    record GatewaySubmitOutcome(
            String channelCode,
            String channelName,
            String gatewayTxnNo,
            String providerTxnNo,
            boolean asyncProcessing,
            String message
    ) {
    }

    List<BankGatewayChannelDO> listChannels();

    BankGatewayChannelDO updateChannel(BankGatewayChannelSaveReqVO reqVO);

    PageResult<BankGatewayTxnDO> getTxnPage(String bizType, String status, String channelCode,
                                            String keyword, int pageNo, int pageSize);

    List<BankCardVerifyLogDO> listVerifyLogs(Long fundAccountId, int limit);

    /** 为清算单据（代扣/划款）路由并发起资金网关指令 */
    GatewaySubmitOutcome submitBillOrder(SettlementBillDO bill, String bizType, String channelCode, String remark);

    /** 接收并验签外部银行/支付通道异步 Webhook 回调（HMAC-SHA256 / RSA2 + 时间戳与Nonce防重放） */
    default Map<String, Object> handleWebhookCallback(String channelCode, String timestamp, String signature, String rawBody) {
        return handleWebhookCallback(channelCode, timestamp, signature, null, rawBody);
    }

    Map<String, Object> handleWebhookCallback(String channelCode, String timestamp, String signature,
                                              String nonce, String rawBody);

    /** 从外部直联网关主动拉取对账单并自动触发三方勾兑 */
    Map<String, Object> pullChannelStatements(String channelCode, java.time.LocalDate statementDate, String operator);

    /** 校验通道签名配置与直联参数就绪状态（不暴露密钥原文） */
    Map<String, Object> inspectChannelReadiness(String channelCode);

    /** 执行通道协议、端点与 mTLS 证书联调体检 */
    Map<String, Object> probeChannelConnectivity(String channelCode);

    /** 运营端受控触发仿真异步通道回调（到账 / 退票），仅限 MOCK / OFFLINE_FLOW */
    Map<String, Object> manualTriggerCallback(String gatewayTxnNo, String targetStatus, String failReason);

    /** 主动轮询查证 PROCESSING 在途网关流水并推进终态 */
    Map<String, Object> pollProcessingTransactions(String channelCode, int limit);

    long countUnsettledThrough(java.time.LocalDate bizDate);

    /** 当银行流水或三方对账单手工/自动核销命中某清算单据时，同步关闭关联的 PROCESSING 网关流水 */
    boolean settleMatchedBillGatewayTxn(Long billId, String bankTxnNo, String source);

    /** 当三方银行对账单出现「GW...」前缀客户充提流水时，尝试直接驱动异步充值/提现终态 */
    boolean tryMatchBankStatementForGatewayTxn(String summaryOrTxnNo, Long bankAmountFen, String bankTxnNo,
                                               Integer direction, String counterAccountNo);
}
