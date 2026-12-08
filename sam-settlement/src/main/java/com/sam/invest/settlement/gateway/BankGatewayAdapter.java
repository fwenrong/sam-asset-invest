package com.sam.invest.settlement.gateway;

import com.sam.invest.settlement.dal.dataobject.BankGatewayChannelDO;
import com.sam.invest.settlement.dal.dataobject.BankGatewayTxnDO;

/**
 * 多银行资金通道统一适配器 SPI。
 * <p>新增银行直联或三方支付只需实现本接口并在 {@code bank_gateway_channel} 注册编码。
 */
public interface BankGatewayAdapter {

    /** 该适配器支持的 providerType（如 MOCK / OFFLINE_FLOW / HTTP_REST） */
    String providerType();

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
}
