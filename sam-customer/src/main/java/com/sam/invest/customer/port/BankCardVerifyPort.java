package com.sam.invest.customer.port;

/**
 * 银行卡四要素实名认证跨模块端口（由资金清算模块按所选通道适配器实现，保持单向模块依赖）。
 */
public interface BankCardVerifyPort {

    record VerifyRequest(
            Long customerId,
            Long fundAccountId,
            String channelCode,
            String accountName,
            String idType,
            String idNo,
            String bankName,
            String bankAccountNo,
            String mobile
    ) {
    }

    record VerifyResult(
            boolean passed,
            String channelCode,
            String traceNo,
            String failReason,
            String verifyNo
    ) {
    }

    VerifyResult verifyFourFactor(VerifyRequest req);
}
