package com.sam.invest.settlement.gateway;

import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.settlement.dal.dataobject.BankGatewayChannelDO;
import com.sam.invest.settlement.dal.dataobject.BankGatewayTxnDO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 银行流水/三方对账单线下核销适配器（OFFLINE_FLOW）：
 * 提交后立即置为 PROCESSING，等待资金运营人员导入银行流水或三方 CSV 对账单自动核销完成/退票回退。
 */
@Component
@RequiredArgsConstructor
public class OfflineStatementAdapter implements BankGatewayAdapter {

    private final SerialService serialService;

    @Override
    public String providerType() {
        return "OFFLINE_FLOW";
    }

    @Override
    public GatewaySubmitResult submitTransfer(GatewaySubmitRequest request) {
        BankGatewayTxnDO txn = request.txn();
        String providerTxnNo = "WAITFLOW-" + txn.getGatewayTxnNo();
        return new GatewaySubmitResult(
                true,
                "PROCESSING",
                providerTxnNo,
                "{\"mode\":\"OFFLINE_FLOW\",\"awaitingBankStatement\":true}",
                null
        );
    }

    @Override
    public GatewayQueryResult queryStatus(BankGatewayChannelDO channel, BankGatewayTxnDO txn) {
        return new GatewayQueryResult(txn.getStatus(), txn.getProviderTxnNo(),
                "{\"mode\":\"OFFLINE_FLOW\",\"hint\":\"等待导入银行流水/CSV对账单自动匹配核销\"}", null);
    }

    @Override
    public FourFactorResult verifyFourFactor(FourFactorRequest req) {
        String key = serialService.dateKey("YZ");
        String traceNo = "OFFLINE-" + serialService.nextFormatted(key, 6);
        if (!StringUtils.hasText(req.accountName()) || !GatewayCryptoUtil.isValidCertNo(req.idType(), req.idNo())
                || !GatewayCryptoUtil.isValidBankCardLuhn(req.bankAccountNo())
                || !GatewayCryptoUtil.isValidMobile(req.mobile())) {
            return new FourFactorResult(false, traceNo, "四要素基础规则校验未通过（请检查姓名/身份证/卡号Luhn/手机号）");
        }
        return new FourFactorResult(true, traceNo, null);
    }
}
