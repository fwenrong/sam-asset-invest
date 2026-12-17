package com.sam.invest.settlement.gateway;

import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.settlement.dal.dataobject.BankGatewayChannelDO;
import com.sam.invest.settlement.dal.dataobject.BankGatewayTxnDO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDate;

import static com.sam.invest.settlement.gateway.GatewayCryptoUtil.escapeXml;
import static com.sam.invest.settlement.gateway.GatewayCryptoUtil.extractXmlTag;

/**
 * 招商银行银企直联 / CBS 私有 XML 报文适配器（providerType = CMB_H2H）。
 * <p>支持招行标准 {@code <CMBSDKPGK>} 请求封包与响应解析（DCPAYMNT 支付 / NTQRYEBP 查证 / GetTransInfoEX 对账）。
 */
@Component
@RequiredArgsConstructor
public class CmbDirectGatewayAdapter implements BankGatewayAdapter {

    private final GatewayHttpSupport httpSupport;

    @Override
    public String providerType() {
        return "CMB_H2H";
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

        String funNam = "BILL_WITHHOLD".equals(txn.getBizType()) ? "NTAGCDED" : "DCPAYMNT";
        String xml = buildTransferXml(spec, ch, txn, funNam);
        String respXml = httpSupport.postSignedPayload(spec, "/cmb/xml", "application/xml; charset=UTF-8",
                xml, txn.getGatewayTxnNo());

        String retCod = extractXmlTag(respXml, "RETCOD");
        String errMsg = extractXmlTag(respXml, "ERRMSG");
        String reqNbr = firstNonBlank(extractXmlTag(respXml, "REQNBR"), extractXmlTag(respXml, "SQRNBR"));
        String stsCod = extractXmlTag(respXml, "STSCOD").toUpperCase();
        String rtnFlg = extractXmlTag(respXml, "RTNFLG").toUpperCase();

        if (!"0".equals(retCod) && !"0000".equals(retCod) && StringUtils.hasText(retCod)) {
            return new GatewaySubmitResult(false, "REJECTED", reqNbr, respXml,
                    StringUtils.hasText(errMsg) ? errMsg : "招行直联拒绝受理 RETCOD=" + retCod);
        }
        if ("F".equals(rtnFlg) || "B".equals(rtnFlg) || "FAILED".equals(stsCod)) {
            return new GatewaySubmitResult(false, "REJECTED", reqNbr, respXml,
                    StringUtils.hasText(errMsg) ? errMsg : "招行付款受理失败");
        }
        boolean syncFinal = !Integer.valueOf(1).equals(ch.getAsyncMode()) && ("S".equals(rtnFlg) || "FIN".equals(stsCod));
        return new GatewaySubmitResult(true, syncFinal ? "FINAL_SUCCESS" : "PROCESSING", reqNbr, respXml, null);
    }

    @Override
    public GatewayQueryResult queryStatus(BankGatewayChannelDO channel, BankGatewayTxnDO txn) {
        GatewayHttpSupport.EndpointSpec spec = httpSupport.resolveEndpoint(channel);
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<CMBSDKPGK>"
                + "<INFO><FUNNAM>NTQRYEBP</FUNNAM><DATTYP>2</DATTYP>"
                + "<LGNNAM>" + escapeXml(spec.loginName()) + "</LGNNAM></INFO>"
                + "<SDKQRYRQX><YURREF>" + escapeXml(txn.getGatewayTxnNo()) + "</YURREF>"
                + "<REQNBR>" + escapeXml(txn.getProviderTxnNo()) + "</REQNBR></SDKQRYRQX>"
                + "</CMBSDKPGK>";
        String respXml = httpSupport.postSignedPayload(spec, "/cmb/xml", "application/xml; charset=UTF-8", xml, null);
        String retCod = extractXmlTag(respXml, "RETCOD");
        if ("-9".equals(retCod) || "NOT_FOUND".equalsIgnoreCase(retCod)) {
            return new GatewayQueryResult("NOT_FOUND", "", respXml, "招行查无此参考号");
        }
        String rtnFlg = extractXmlTag(respXml, "RTNFLG").toUpperCase();
        String stsCod = extractXmlTag(respXml, "STSCOD").toUpperCase();
        String reqNbr = firstNonBlank(extractXmlTag(respXml, "REQNBR"), txn.getProviderTxnNo());
        String errMsg = extractXmlTag(respXml, "ERRMSG");

        String status = switch (rtnFlg) {
            case "S", "Y", "SUCCESS" -> "SUCCESS";
            case "B", "R", "BOUNCED" -> "BOUNCED";
            case "F", "FAILED" -> "FAILED";
            default -> "OPR".equals(stsCod) || "AUT".equals(stsCod) ? "PROCESSING" : "PROCESSING";
        };
        return new GatewayQueryResult(status, reqNbr == null ? "" : reqNbr, respXml,
                StringUtils.hasText(errMsg) ? errMsg : null);
    }

    @Override
    public FourFactorResult verifyFourFactor(FourFactorRequest req) {
        GatewayHttpSupport.EndpointSpec spec = httpSupport.resolveEndpoint(req.channel());
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<CMBSDKPGK><INFO><FUNNAM>NTCARDCHK</FUNNAM><DATTYP>2</DATTYP>"
                + "<LGNNAM>" + escapeXml(spec.loginName()) + "</LGNNAM></INFO>"
                + "<SDKCHK4X><EACNAM>" + escapeXml(req.accountName()) + "</EACNAM>"
                + "<IDTYPE>" + escapeXml(req.idType()) + "</IDTYPE>"
                + "<IDNBR>" + escapeXml(req.idNo()) + "</IDNBR>"
                + "<EACNBR>" + escapeXml(req.bankAccountNo()) + "</EACNBR>"
                + "<MOBILE>" + escapeXml(req.mobile()) + "</MOBILE></SDKCHK4X></CMBSDKPGK>";
        String respXml = httpSupport.postSignedPayload(spec, "/cmb/xml", "application/xml; charset=UTF-8", xml, null);
        String retCod = extractXmlTag(respXml, "RETCOD");
        boolean passed = "0".equals(retCod) || "0000".equals(retCod) || "Y".equalsIgnoreCase(extractXmlTag(respXml, "PASSED"));
        String traceNo = firstNonBlank(extractXmlTag(respXml, "TRACENO"), extractXmlTag(respXml, "REQNBR"));
        String errMsg = extractXmlTag(respXml, "ERRMSG");
        return new FourFactorResult(passed, traceNo == null ? "" : traceNo,
                passed ? null : (StringUtils.hasText(errMsg) ? errMsg : "招行四要素鉴权未通过"));
    }

    @Override
    public StatementFetchResult fetchStatements(BankGatewayChannelDO channel, LocalDate statementDate) {
        GatewayHttpSupport.EndpointSpec spec = httpSupport.resolveEndpoint(channel);
        String ymd = statementDate.toString().replace("-", "");
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<CMBSDKPGK><INFO><FUNNAM>GetTransInfoEX</FUNNAM><DATTYP>2</DATTYP>"
                + "<LGNNAM>" + escapeXml(spec.loginName()) + "</LGNNAM></INFO>"
                + "<SDKTSINFX><BGNDAT>" + ymd + "</BGNDAT><ENDDAT>" + ymd + "</ENDDAT></SDKTSINFX></CMBSDKPGK>";
        String path = "/statements".equals(spec.statementPath()) ? "/cmb/xml" : spec.statementPath();
        String resp = httpSupport.postSignedPayload(spec, path, "application/xml; charset=UTF-8", xml, null);
        String csv = extractXmlTag(resp, "CSV");
        if (!StringUtils.hasText(csv)) {
            csv = resp;
        }
        return new StatementFetchResult(true, "CSV", csv, "招行 GetTransInfoEX 对账单拉取完成");
    }

    public String buildTransferXml(GatewayHttpSupport.EndpointSpec spec, BankGatewayChannelDO ch,
                                   BankGatewayTxnDO txn, String funNam) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<CMBSDKPGK>"
                + "<INFO><FUNNAM>" + funNam + "</FUNNAM><DATTYP>2</DATTYP>"
                + "<LGNNAM>" + escapeXml(spec.loginName()) + "</LGNNAM>"
                + "<MERID>" + escapeXml(spec.merchantId()) + "</MERID></INFO>"
                + "<SDKPAYRQX>"
                + "<YURREF>" + escapeXml(txn.getGatewayTxnNo()) + "</YURREF>"
                + "<DBTACC>" + escapeXml(txn.getOurAccountNo()) + "</DBTACC>"
                + "<CRTACC>" + escapeXml(txn.getBankAccountNo()) + "</CRTACC>"
                + "<CRTNAM>" + escapeXml(txn.getCustomerName()) + "</CRTNAM>"
                + "<CRTBNK>" + escapeXml(txn.getBankName()) + "</CRTBNK>"
                + "<TRSAMT>" + MoneyUtil.toYuanPlain(txn.getAmount()) + "</TRSAMT>"
                + "<CCYNBR>10</CCYNBR>"
                + "<NUSAGE>" + escapeXml(txn.getRemark()) + "</NUSAGE>"
                + "<BUSCOD>N02031</BUSCOD>"
                + "</SDKPAYRQX></CMBSDKPGK>";
    }

    private static String firstNonBlank(String a, String b) {
        return StringUtils.hasText(a) ? a : (StringUtils.hasText(b) ? b : "");
    }
}
