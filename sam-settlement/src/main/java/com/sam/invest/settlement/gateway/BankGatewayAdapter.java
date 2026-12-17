package com.sam.invest.settlement.gateway;

import com.sam.invest.settlement.dal.dataobject.BankGatewayChannelDO;
import com.sam.invest.settlement.dal.dataobject.BankGatewayTxnDO;

/**
 * 多银行资金通道统一适配器 SPI。
 * <p>新增银行直联或三方支付只需实现本接口并在 {@code bank_gateway_channel} 注册编码。
 */
public interface BankGatewayAdapter {

    /** 该适配器支持的 providerType（如 MOCK / OFFLINE_FLOW / HTTP_REST / CMB_H2H / ICBC_H2H / ALIPAY_ENT / UNIONPAY_VERIFY4） */
    String providerType();

    /** 是否为真实外部 HTTP 直联协议（开启 PREPARED 发件箱防丢单、证书校验与禁止手工仿真回调） */
    default boolean isExternalHttpProtocol() {
        return false;
    }

    default void validateSubmission(BankGatewayChannelDO channel) {}

    record GatewaySubmitRequest(
            BankGatewayChannelDO channel,
            BankGatewayTxnDO txn,
            String idNo
    ) {
    }

    record GatewaySubmitResult(
            boolean accepted,
            /** FINAL_SUCCESS / PROCESSING / REJECTED */
            String resultStatus,
            String providerTxnNo,
            String rawPayload,
            String failReason
    ) {
    }

    record GatewayQueryResult(
            /** PROCESSING / SUCCESS / BOUNCED / FAILED / UNKNOWN / NOT_FOUND */
            String status,
            String providerTxnNo,
            String rawPayload,
            String failReason
    ) {
    }

    record FourFactorRequest(
            BankGatewayChannelDO channel,
            String accountName,
            String idType,
            String idNo,
            String bankName,
            String bankAccountNo,
            String mobile
    ) {
    }

    record FourFactorResult(
            boolean passed,
            String traceNo,
            String failReason
    ) {
    }

    /** 提交划款 / 代扣 / 充值 / 提现指令 */
    GatewaySubmitResult submitTransfer(GatewaySubmitRequest request);

    /** 主动查证在途 PROCESSING 流水状态（支持对账补偿与异步查单） */
    default GatewayQueryResult queryStatus(BankGatewayChannelDO channel, BankGatewayTxnDO txn) {
        return new GatewayQueryResult(txn.getStatus(), txn.getProviderTxnNo(), null, null);
    }

    /** 银行卡四要素实名认证 */
    FourFactorResult verifyFourFactor(FourFactorRequest request);

    record StatementFetchResult(
            boolean supported,
            String format,
            String rawContent,
            String message
    ) {
    }

    /** 主动拉取指定渠道指定对账日期的银行外部对账单明细（CSV/JSON内容），供自动勾兑流水线消费 */
    default StatementFetchResult fetchStatements(BankGatewayChannelDO channel, java.time.LocalDate statementDate) {
        return new StatementFetchResult(false, "NONE", "", "该通道未实现在线拉取对账单，请使用本地上传对账单导入");
    }
}
