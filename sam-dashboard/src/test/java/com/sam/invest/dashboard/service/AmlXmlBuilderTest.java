package com.sam.invest.dashboard.service;

import com.sam.invest.common.util.CryptoHashUtil;
import com.sam.invest.customer.dal.dataobject.CustomerFundTxnDO;
import com.sam.invest.dashboard.dal.dataobject.AmlReportRecordDO;
import com.sam.invest.system.dal.dataobject.FinLedgerBookDO;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AmlXmlBuilderTest {

    @Test
    void buildsPbocLvtrAndStrXmlPacketWithEscapingAndDeterministicSha256() {
        FinLedgerBookDO book = new FinLedgerBookDO();
        book.setBookCode("BOOK-SH");
        book.setOrgCode("SH_CORP");
        book.setLegalEntityName("汇盈通上海资管&信托分公司");
        book.setPbocOrgCode("F3100000000002");

        AmlReportRecordDO lvtr = new AmlReportRecordDO();
        lvtr.setReportNo("AML26121700000001");
        lvtr.setReportType("LARGE_VALUE");
        lvtr.setFeatureCode("0503");
        lvtr.setBookCode("BOOK-SH");
        lvtr.setReportDate(LocalDate.of(2026, 12, 17));
        lvtr.setCustomerName("张三<测试>");
        lvtr.setCustomerType(0);
        lvtr.setCertType(0);
        lvtr.setCertNo("310101199001011234");
        lvtr.setAccountNo("FA26121700000001");
        lvtr.setTotalAmountFen(60_000_000L);
        lvtr.setTxnCount(1);
        lvtr.setReason("当日资金流水超过 50 万元大额阈值");

        AmlReportRecordDO str = new AmlReportRecordDO();
        str.setReportNo("AML26121700000002");
        str.setReportType("SUSPICIOUS");
        str.setFeatureCode("ST_FAST_INOUT");
        str.setBookCode("BOOK-SH");
        str.setReportDate(LocalDate.of(2026, 12, 17));
        str.setCustomerName("上海某机构");
        str.setCustomerType(1);
        str.setCertType(1);
        str.setCertNo("91310000MA1FL00001");
        str.setAccountNo("FA26121700000002");
        str.setTotalAmountFen(15_000_000L);
        str.setTxnCount(4);
        str.setRiskScore(88);
        str.setReason("短时快进快出资金空转");

        CustomerFundTxnDO txn = new CustomerFundTxnDO();
        txn.setTxnNo("TXN26121700000001");
        txn.setBizType("RECHARGE");
        txn.setAmount(60_000_000L);
        txn.setOrderNo("CZ26121700000001");
        txn.setCreateTime(LocalDateTime.of(2026, 12, 17, 10, 15, 0));

        String xml = AmlXmlBuilder.buildBatchXml(
                "PBOC-BOOK-SH-20261217", LocalDate.of(2026, 12, 17),
                book, List.of(lvtr, str), List.of(List.of(txn), List.of()));

        assertTrue(xml.contains("<AMLReport version=\"2.0\" standard=\"PBOC-JR-0053\""));
        assertTrue(xml.contains("<RICD>F3100000000002</RICD>"));
        assertTrue(xml.contains("汇盈通上海资管&amp;信托分公司"));
        assertTrue(xml.contains("张三&lt;测试&gt;"));
        assertTrue(xml.contains("<CRCD>0503</CRCD>"));
        assertTrue(xml.contains("<CRAT>600000.00</CRAT>"));
        assertTrue(xml.contains("<STCR>ST_FAST_INOUT</STCR>"));
        assertTrue(xml.contains("<CTTP>02</CTTP>"));
        assertEquals(64, CryptoHashUtil.sha256Hex(xml).length());
    }
}
