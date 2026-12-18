package com.sam.invest.customer.port;

/**
 * 客户资金账户充提网关端口（由资金清算模块注入实现，衔接多银行网关异步受理/回调/对账）。
 */
public interface CustomerFundGatewayPort {

    record CapitalTransferRequest(
            String bizType,
            Long fundAccountId,
            String accountNo,
            Long customerId,
            String customerName,
            Long amountFen,
            String bankName,
            String bankAccountNo,
            String channelCode,
            String clientReqId,
            String remark
    ) {
    }

    record CapitalTransferResult(
            boolean accepted,
            boolean asyncProcessing,
            boolean idempotentReplay,
            String channelCode,
            String gatewayTxnNo,
            String providerTxnNo,
            String message
    ) {
    }

    default CapitalTransferResult findByClientReqId(String clientReqId, String bizType, Long accountId, Long amountFen) {
        return null;
    }

    default boolean requiresVerifiedCardForWithdraw(String requestedChannelCode, String bankName) {
        return requestedChannelCode != null && !"mock".equalsIgnoreCase(requestedChannelCode.trim());
    }

    CapitalTransferResult submitCustomerCapital(CapitalTransferRequest req);
}
