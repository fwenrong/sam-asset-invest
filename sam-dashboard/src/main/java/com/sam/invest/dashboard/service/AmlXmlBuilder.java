package com.sam.invest.dashboard.service;

import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.customer.dal.dataobject.CustomerFundTxnDO;
import com.sam.invest.dashboard.dal.dataobject.AmlReportRecordDO;
import com.sam.invest.system.dal.dataobject.FinLedgerBookDO;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 中国人民银行反洗钱监测中心标准报送报文（LVTR 大额交易 / STR 可疑交易）XML 构建器。
 */
public final class AmlXmlBuilder {

    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");

    private AmlXmlBuilder() {
    }

    public static String buildSingleReportXml(AmlReportRecordDO report, FinLedgerBookDO book,
                                              List<CustomerFundTxnDO> txns) {
        return buildBatchXml(
                report.getReportNo(),
                report.getReportDate() != null ? report.getReportDate() : LocalDate.now(),
                book,
                List.of(report),
                txns != null ? List.of(txns) : List.of());
    }

    public static String buildBatchXml(String packetNo, LocalDate reportDate, FinLedgerBookDO book,
                                       List<AmlReportRecordDO> records,
                                       List<List<CustomerFundTxnDO>> txnsPerRecord) {
        StringBuilder sb = new StringBuilder(2048);
        String pbocCode = book != null && StringUtils.hasText(book.getPbocOrgCode())
                ? book.getPbocOrgCode()
                : (records != null && !records.isEmpty() && StringUtils.hasText(records.get(0).getPbocOrgCode())
                ? records.get(0).getPbocOrgCode() : "F1000000000001");
        String entityName = book != null && StringUtils.hasText(book.getLegalEntityName())
                ? book.getLegalEntityName()
                : (records != null && !records.isEmpty() && StringUtils.hasText(records.get(0).getLegalEntityName())
                ? records.get(0).getLegalEntityName() : "汇盈通基金管理有限公司");
        String bookCode = book != null ? book.getBookCode()
                : (records != null && !records.isEmpty() ? records.get(0).getBookCode() : "BOOK-HQ");
        String rptDateStr = (reportDate != null ? reportDate : LocalDate.now()).format(DATE_FMT);

        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<AMLReport version=\"2.0\" standard=\"PBOC-JR-0053\" packetNo=\"")
                .append(esc(packetNo)).append("\" generatedAt=\"")
                .append(LocalDateTime.now().format(TS_FMT)).append("\">\n");
        sb.append("  <RBIF>\n");
        tag(sb, 4, "RICD", pbocCode);
        tag(sb, 4, "RINM", entityName);
        tag(sb, 4, "BookCode", bookCode);
        tag(sb, 4, "RPDT", rptDateStr);
        tag(sb, 4, "CTTN", String.valueOf(records == null ? 0 : records.size()));
        sb.append("  </RBIF>\n");

        sb.append("  <CATIs>\n");
        if (records != null) {
            for (int i = 0; i < records.size(); i++) {
                AmlReportRecordDO r = records.get(i);
                if (!"LARGE_VALUE".equals(r.getReportType())) {
                    continue;
                }
                List<CustomerFundTxnDO> txns = (txnsPerRecord != null && i < txnsPerRecord.size())
                        ? txnsPerRecord.get(i) : List.of();
                appendCati(sb, r, txns);
            }
        }
        sb.append("  </CATIs>\n");

        sb.append("  <STIFs>\n");
        if (records != null) {
            for (int i = 0; i < records.size(); i++) {
                AmlReportRecordDO r = records.get(i);
                if (!"SUSPICIOUS".equals(r.getReportType())) {
                    continue;
                }
                List<CustomerFundTxnDO> txns = (txnsPerRecord != null && i < txnsPerRecord.size())
                        ? txnsPerRecord.get(i) : List.of();
                appendStif(sb, r, txns);
            }
        }
        sb.append("  </STIFs>\n");
        sb.append("</AMLReport>\n");
        return sb.toString();
    }

    private static void appendCati(StringBuilder sb, AmlReportRecordDO r, List<CustomerFundTxnDO> txns) {
        sb.append("    <CATI reportNo=\"").append(esc(r.getReportNo())).append("\">\n");
        tag(sb, 6, "CTNM", r.getCustomerName());
        tag(sb, 6, "CTTP", Integer.valueOf(1).equals(r.getCustomerType()) ? "02" : "01");
        tag(sb, 6, "CITP", mapCertType(r.getCertType()));
        tag(sb, 6, "CTID", r.getCertNo());
        tag(sb, 6, "CRCD", nonBlank(r.getFeatureCode(), "0503"));
        tag(sb, 6, "CTAC", r.getAccountNo());
        tag(sb, 6, "HTDT", r.getReportDate() != null ? r.getReportDate().format(DATE_FMT) : "");
        tag(sb, 6, "CRAT", MoneyUtil.toYuanPlain(r.getTotalAmountFen()));
        tag(sb, 6, "TXCNT", String.valueOf(r.getTxnCount() != null ? r.getTxnCount() : 0));
        tag(sb, 6, "RPDESC", r.getReason());
        appendTxns(sb, txns);
        sb.append("    </CATI>\n");
    }

    private static void appendStif(StringBuilder sb, AmlReportRecordDO r, List<CustomerFundTxnDO> txns) {
        sb.append("    <STIF reportNo=\"").append(esc(r.getReportNo())).append("\">\n");
        tag(sb, 6, "CTNM", r.getCustomerName());
        tag(sb, 6, "CTTP", Integer.valueOf(1).equals(r.getCustomerType()) ? "02" : "01");
        tag(sb, 6, "CITP", mapCertType(r.getCertType()));
        tag(sb, 6, "CTID", r.getCertNo());
        tag(sb, 6, "STCR", nonBlank(r.getFeatureCode(), "ST_ANOMALY"));
        tag(sb, 6, "CTAC", r.getAccountNo());
        tag(sb, 6, "HTDT", r.getReportDate() != null ? r.getReportDate().format(DATE_FMT) : "");
        tag(sb, 6, "STAMT", MoneyUtil.toYuanPlain(r.getTotalAmountFen()));
        tag(sb, 6, "RKSCR", String.valueOf(r.getRiskScore() != null ? r.getRiskScore() : 60));
        tag(sb, 6, "STDG", r.getReason());
        appendTxns(sb, txns);
        sb.append("    </STIF>\n");
    }

    private static void appendTxns(StringBuilder sb, List<CustomerFundTxnDO> txns) {
        sb.append("      <TSDTs>\n");
        if (txns != null) {
            for (CustomerFundTxnDO t : txns) {
                sb.append("        <TSDT>\n");
                tag(sb, 10, "TICD", t.getTxnNo());
                tag(sb, 10, "BIZTP", t.getBizType());
                tag(sb, 10, "CRTP", "CNY");
                tag(sb, 10, "CRAT", MoneyUtil.toYuanPlain(t.getAmount()));
                tag(sb, 10, "TSTM", t.getCreateTime() != null ? t.getCreateTime().format(TS_FMT) : "");
                tag(sb, 10, "ORDRNO", nonBlank(t.getOrderNo(), t.getBillNo()));
                sb.append("        </TSDT>\n");
            }
        }
        sb.append("      </TSDTs>\n");
    }

    private static String mapCertType(Integer certType) {
        if (certType == null) {
            return "11";
        }
        return switch (certType) {
            case 0 -> "11"; // 居民身份证
            case 1 -> "31"; // 统一社会信用代码
            case 2 -> "14"; // 护照
            default -> "19";
        };
    }

    private static String nonBlank(String v, String fallback) {
        return StringUtils.hasText(v) ? v : (fallback == null ? "" : fallback);
    }

    private static void tag(StringBuilder sb, int indent, String name, String val) {
        sb.append(" ".repeat(indent)).append('<').append(name).append('>')
                .append(esc(val))
                .append("</").append(name).append(">\n");
    }

    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
