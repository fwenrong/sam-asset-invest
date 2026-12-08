package com.sam.invest.settlement.gateway;

import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.settlement.dal.dataobject.BankGatewayChannelDO;
import com.sam.invest.settlement.dal.dataobject.BankGatewayTxnDO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 模拟通道适配器：
 * - asyncMode=0（mock）：即时返回 FINAL_SUCCESS，保障存量交易与压测脚本零等待闭环；
 * - asyncMode=1（mock-async）：返回 PROCESSING，等待异步 Webhook 回调、退票或主动查证推动终态。
 */
@Component
@RequiredArgsConstructor
public class MockGatewayAdapter implements BankGatewayAdapter {

    private final SerialService serialService;

    @Override
    public String providerType() {
        return "MOCK";
    }

    @Override
    public GatewaySubmitResult submitTransfer(GatewaySubmitRequest request) {
        BankGatewayChannelDO ch = request.channel();
        BankGatewayTxnDO txn = request.txn();
        String key = serialService.dateKey("MOCK");
        String providerTxnNo = key + serialService.nextFormatted(key, 8);
        boolean async = Integer.valueOf(1).equals(ch.getAsyncMode());
        if (txn.getAmount() == null || txn.getAmount() <= 0) {
            return new GatewaySubmitResult(false, "REJECTED", null, null, "金额必须大于 0");
        }
        if (async) {
            return new GatewaySubmitResult(
                    true,
                    "PROCESSING",
                    providerTxnNo,
                    "{\"mode\":\"MOCK_ASYNC\",\"status\":\"PROCESSING\",\"providerTxnNo\":\"" + providerTxnNo + "\"}",
                    null
            );
        }
        return new GatewaySubmitResult(
                true,
                "FINAL_SUCCESS",
                providerTxnNo,
                "{\"mode\":\"MOCK_SYNC\",\"status\":\"SUCCESS\",\"providerTxnNo\":\"" + providerTxnNo + "\"}",
                null
        );
    }

    @Override
    public GatewayQueryResult queryStatus(BankGatewayChannelDO channel, BankGatewayTxnDO txn) {
        if ("PROCESSING".equals(txn.getStatus()) && StringUtils.hasText(txn.getRemark())
                && txn.getRemark().contains("MOCK_BOUNCE")) {
            return new GatewayQueryResult("BOUNCED", txn.getProviderTxnNo(),
                    "{\"mode\":\"MOCK_QUERY\",\"status\":\"BOUNCED\"}", "模拟行内退票：收款人户名不符");
        }
        return new GatewayQueryResult(txn.getStatus(), txn.getProviderTxnNo(),
                "{\"mode\":\"MOCK_QUERY\",\"status\":\"" + txn.getStatus() + "\"}", null);
    }

    @Override
    public FourFactorResult verifyFourFactor(FourFactorRequest req) {
        String key = serialService.dateKey("MOCK");
        String traceNo = "4F" + serialService.nextFormatted(key, 8);
        if (!StringUtils.hasText(req.accountName()) || req.accountName().trim().length() < 2) {
            return new FourFactorResult(false, traceNo, "持卡人姓名格式不合法");
        }
        if (!GatewayCryptoUtil.isValidCertNo(req.idType(), req.idNo())) {
            return new FourFactorResult(false, traceNo, "证件号码校验位不合法");
        }
        if (!GatewayCryptoUtil.isValidBankCardLuhn(req.bankAccountNo())) {
            return new FourFactorResult(false, traceNo, "银行卡号 Luhn 校验未通过");
        }
        if (!GatewayCryptoUtil.isValidMobile(req.mobile())) {
            return new FourFactorResult(false, traceNo, "银行预留手机号格式不合法");
        }
        if (req.bankAccountNo().trim().endsWith("0000")) {
            return new FourFactorResult(false, traceNo, "发卡行返回：持卡人四要素鉴权不匹配");
        }
        return new FourFactorResult(true, traceNo, null);
    }
}
