package com.sam.invest.settlement.gateway;

import com.sam.invest.settlement.dal.dataobject.BankGatewayChannelDO;
import com.sam.invest.settlement.dal.dataobject.BankGatewayTxnDO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

import static com.sam.invest.settlement.gateway.GatewayCryptoUtil.escapeXml;
import static com.sam.invest.settlement.gateway.GatewayCryptoUtil.extractXmlTag;

/**
 * 工商银行银企互联 H2H 私有 XML 报文适配器（providerType = ICBC_H2H）。
 * <p>采用工行标准 {@code <CMS><eb><pub>...</pub><in>...</in></eb></CMS>} 格式封装 PAYENT / QPAYENT / QHISD。
 */
@Component
@RequiredArgsConstructor
public class IcbcH2hGatewayAdapter implements BankGatewayAdapter {

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HHmmss");

    private final GatewayHttpSupport httpSupport;

    @Override
    public String providerType() {
        return "ICBC_H2H";
    }

    @Override
    public boolean isExternalHttpProtocol() {
        return true;
    }

    @Override
    public void validateSubmission(BankGatewayChannelDO channel) {
        httpSupport.validateHttpUrl(channel);
    }

    @Override
    public GatewaySubmitResult submitTransfer(GatewaySubmitRequest request) {
        BankGatewayChannelDO ch = request.channel();
        BankGatewayTxnDO txn = request.txn();
        GatewayHttpSupport.EndpointSpec spec = httpSupport.resolveEndpoint(ch);

        String transCode = "BILL_WITHHOLD".equals(txn.getBizType()) ? "PERDEDUCT" : "PAYENT";
        String xml = buildIcbcXml(spec, txn, transCode);
        String respXml = httpSupport.postSignedPayload(spec, "/icbc/h2h", "application/xml; charset=UTF-8",
                xml, txn.getGatewayTxnNo());

        String retCode = extractXmlTag(respXml, "RetCode");
        String retMsg = extractXmlTag(respXml, "RetMsg");
        String serialNo = firstNonBlank(extractXmlTag(respXml, "SerialNo"), extractXmlTag(respXml, "iSeqno"));
        String result = extractXmlTag(respXml, "Result").toUpperCase();

        if (StringUtils.hasText(retCode) && !"0".equals(retCode) && !"00000".equals(retCode)) {
            return new GatewaySubmitResult(false, "REJECTED", serialNo, respXml,
                    StringUtils.hasText(retMsg) ? retMsg : "工行 H2H 拒绝受理 RetCode=" + retCode);
        }
        if ("6".equals(result) || "FAILED".equals(result)) {
            return new GatewaySubmitResult(false, "REJECTED", serialNo, respXml,
                    StringUtils.hasText(retMsg) ? retMsg : "工行指令提交失败");
        }
        boolean syncFinal = !Integer.valueOf(1).equals(ch.getAsyncMode()) && ("7".equals(result) || "SUCCESS".equals(result));
        return new GatewaySubmitResult(true, syncFinal ? "FINAL_SUCCESS" : "PROCESSING", serialNo, respXml, null);
    }

    @Override
    public GatewayQueryResult queryStatus(BankGatewayChannelDO channel, BankGatewayTxnDO txn) {
        GatewayHttpSupport.EndpointSpec spec = httpSupport.resolveEndpoint(channel);
        LocalDateTime now = LocalDateTime.now();
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<CMS><eb><pub><TransCode>QPAYENT</TransCode>"
                + "<CIS>" + escapeXml(spec.corpNo()) + "</CIS>"
                + "<ID>" + escapeXml(spec.loginName()) + "</ID>"
                + "<TranDate>" + now.format(DATE_FMT) + "</TranDate>"
                + "<TranTime>" + now.format(TIME_FMT) + "</TranTime>"
                + "<fSeqno>" + escapeXml(txn.getGatewayTxnNo()) + "</fSeqno></pub>"
                + "<in><QryfSeqno>" + escapeXml(txn.getGatewayTxnNo()) + "</QryfSeqno>"
                + "<QrySerialNo>" + escapeXml(txn.getProviderTxnNo()) + "</QrySerialNo></in></eb></CMS>";
        String respXml = httpSupport.postSignedPayload(spec, "/icbc/h2h", "application/xml; charset=UTF-8", xml, null);
        String retCode = extractXmlTag(respXml, "RetCode");
        if ("404".equals(retCode) || "B0112".equals(retCode)) {
            return new GatewayQueryResult("NOT_FOUND", "", respXml, "工行查无此指令");
        }
        String result = extractXmlTag(respXml, "Result").toUpperCase();
        String serialNo = firstNonBlank(extractXmlTag(respXml, "SerialNo"), txn.getProviderTxnNo());
        String retMsg = extractXmlTag(respXml, "RetMsg");
        String status = switch (result) {
            case "7", "SUCCESS" -> "SUCCESS";
            case "8", "BOUNCED", "RETURNED" -> "BOUNCED";
            case "6", "9", "FAILED" -> "FAILED";
            default -> "PROCESSING";
        };
        return new GatewayQueryResult(status, serialNo, respXml, StringUtils.hasText(retMsg) ? retMsg : null);
    }

    @Override
    public FourFactorResult verifyFourFactor(FourFactorRequest req) {
        GatewayHttpSupport.EndpointSpec spec = httpSupport.resolveEndpoint(req.channel());
        LocalDateTime now = LocalDateTime.now();
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<CMS><eb><pub><TransCode>QAUTH4</TransCode>"
                + "<CIS>" + escapeXml(spec.corpNo()) + "</CIS>"
                + "<ID>" + escapeXml(spec.loginName()) + "</ID>"
                + "<TranDate>" + now.format(DATE_FMT) + "</TranDate>"
                + "<TranTime>" + now.format(TIME_FMT) + "</TranTime></pub>"
                + "<in><AccName>" + escapeXml(req.accountName()) + "</AccName>"
                + "<CertType>" + escapeXml(req.idType()) + "</CertType>"
                + "<CertNo>" + escapeXml(req.idNo()) + "</CertNo>"
                + "<AccNo>" + escapeXml(req.bankAccountNo()) + "</AccNo>"
                + "<Mobile>" + escapeXml(req.mobile()) + "</Mobile></in></eb></CMS>";
        String respXml = httpSupport.postSignedPayload(spec, "/icbc/h2h", "application/xml; charset=UTF-8", xml, null);
        String retCode = extractXmlTag(respXml, "RetCode");
        boolean passed = "0".equals(retCode) || "00000".equals(retCode);
        String traceNo = firstNonBlank(extractXmlTag(respXml, "SerialNo"), extractXmlTag(respXml, "TraceNo"));
        String retMsg = extractXmlTag(respXml, "RetMsg");
        return new FourFactorResult(passed, traceNo, passed ? null : (StringUtils.hasText(retMsg) ? retMsg : "工行四要素认证失败"));
    }

    @Override
    public StatementFetchResult fetchStatements(BankGatewayChannelDO channel, LocalDate statementDate) {
        GatewayHttpSupport.EndpointSpec spec = httpSupport.resolveEndpoint(channel);
        String ymd = statementDate.format(DATE_FMT);
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<CMS><eb><pub><TransCode>QHISD</TransCode>"
                + "<CIS>" + escapeXml(spec.corpNo()) + "</CIS>"
                + "<ID>" + escapeXml(spec.loginName()) + "</ID></pub>"
                + "<in><BeginDate>" + ymd + "</BeginDate><EndDate>" + ymd + "</EndDate></in></eb></CMS>";
        String path = "/statements".equals(spec.statementPath()) ? "/icbc/h2h" : spec.statementPath();
        String resp = httpSupport.postSignedPayload(spec, path, "application/xml; charset=UTF-8", xml, null);
        String csv = extractXmlTag(resp, "CSV");
        return new StatementFetchResult(true, "CSV", StringUtils.hasText(csv) ? csv : resp, "工行 QHISD 历史明细拉取完成");
    }

    public String buildIcbcXml(GatewayHttpSupport.EndpointSpec spec, BankGatewayTxnDO txn, String transCode) {
        LocalDateTime now = LocalDateTime.now();
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<CMS><eb><pub><TransCode>" + transCode + "</TransCode>"
                + "<CIS>" + escapeXml(spec.corpNo()) + "</CIS>"
                + "<ID>" + escapeXml(spec.loginName()) + "</ID>"
                + "<TranDate>" + now.format(DATE_FMT) + "</TranDate>"
                + "<TranTime>" + now.format(TIME_FMT) + "</TranTime>"
                + "<fSeqno>" + escapeXml(txn.getGatewayTxnNo()) + "</fSeqno></pub>"
                + "<in><PayAccNo>" + escapeXml(txn.getOurAccountNo()) + "</PayAccNo>"
                + "<RecAccNo>" + escapeXml(txn.getBankAccountNo()) + "</RecAccNo>"
                + "<RecAccNameCN>" + escapeXml(txn.getCustomerName()) + "</RecAccNameCN>"
                + "<RecBankName>" + escapeXml(txn.getBankName()) + "</RecBankName>"
                + "<TotalAmt>" + (txn.getAmount() == null ? 0L : txn.getAmount()) + "</TotalAmt>"
                + "<CurrType>001</CurrType>"
                + "<Summary>" + escapeXml(txn.getRemark()) + "</Summary></in></eb></CMS>";
    }

    private static String firstNonBlank(String a, String b) {
        return StringUtils.hasText(a) ? a : (StringUtils.hasText(b) ? b : "");
    }
}
