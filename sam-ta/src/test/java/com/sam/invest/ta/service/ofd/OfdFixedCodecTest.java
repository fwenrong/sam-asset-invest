package com.sam.invest.ta.service.ofd;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OfdFixedCodecTest {

    @Test
    void fixedGbkRoundTripPreservesChineseByteWidthsAndNumericScales() {
        LocalDate bizDate = LocalDate.of(2026, 12, 16);
        Map<String, String> a1Row = Map.of(
                "AppSheetSerialNo", "ACC20261216C0001",
                "BusinessCode", "001",
                "TransactionAccountID", "C26121600000001",
                "TAAccountID", "",
                "InvestorName", "汇盈通机构投资者测试账户张三",
                "IndividualOrInstitution", "0",
                "CertificateType", "1",
                "CertificateNo", "91310000MA1FL00001",
                "MobileTelNo", "13800138000",
                "ApplyDate", "20261216"
        );
        String encodedA1 = OfdFixedCodec.encodeFixedFile(
                "SAM001", "CSDSC", bizDate, "001", "A1", OfdFixedCodec.SPEC_A1, List.of(a1Row));
        byte[] gbkBytes = encodedA1.getBytes(OfdFixedCodec.GBK);
        String decodedText = OfdFixedCodec.decodeContentBytes(gbkBytes);

        OfdFixedCodec.ParsedOfd parsed = OfdFixedCodec.parseOfdText(decodedText, "A1");
        assertEquals(OfdFixedCodec.FORMAT_FIXED_GBK, parsed.formatType());
        assertEquals("A1", parsed.fileType());
        assertEquals(1, parsed.rows().size());
        assertEquals("汇盈通机构投资者测试账户张三", parsed.rows().get(0).get("InvestorName"));
        assertEquals("001", parsed.rows().get(0).get("BusinessCode"));

        // 验证 05 净值参数定长编码与 4 位隐含小数解码
        Map<String, String> navRow = Map.of(
                "FundCode", "900001",
                "FundName", "汇盈稳健混合A",
                "NAV", "1.2345",
                "AccumulativeNAV", "1.5678",
                "Profit10k", "0.6543",
                "Annualized7d", "2.4500",
                "NavDate", "20261216",
                "FundStatus", "0"
        );
        String encoded05 = OfdFixedCodec.encodeFixedFile(
                "CSDSC", "SAM001", bizDate, "001", "05", OfdFixedCodec.SPEC_05, List.of(navRow));
        OfdFixedCodec.ParsedOfd parsed05 = OfdFixedCodec.parseOfdText(encoded05, "05");
        assertEquals(1, parsed05.rows().size());
        assertEquals("1.2345", parsed05.rows().get(0).get("NAV"));
        assertEquals("1.5678", parsed05.rows().get(0).get("AccumulativeNAV"));
        assertEquals("汇盈稳健混合A", parsed05.rows().get(0).get("FundName"));
    }

    @Test
    void ofdIndexEncodeAndDecodeRoundTrip() {
        LocalDate bizDate = LocalDate.of(2026, 12, 16);
        byte[] sample = "HELLO_OFD".getBytes(OfdFixedCodec.GBK);
        String sum16 = OfdFixedCodec.sha256Hex(sample).substring(0, 16);
        List<OfdFixedCodec.IndexEntry> entries = List.of(
                new OfdFixedCodec.IndexEntry("OFD_SAM001_CSDSC_20261216_A1.txt", "A1", 2, sample.length, sum16),
                new OfdFixedCodec.IndexEntry("OFD_SAM001_CSDSC_20261216_01.txt", "01", 5, 1024L, sum16)
        );
        String idxText = OfdFixedCodec.encodeIndexFile("SAM001", "CSDSC", bizDate, "001", entries, OfdFixedCodec.FORMAT_FIXED_GBK);
        assertTrue(idxText.startsWith("OFDCFIDX"));
        List<OfdFixedCodec.IndexEntry> parsed = OfdFixedCodec.parseIndexText(idxText);
        assertEquals(2, parsed.size());
        assertEquals("OFD_SAM001_CSDSC_20261216_A1.txt", parsed.get(0).fileName());
        assertEquals(2, parsed.get(0).recordCount());
        assertEquals(sample.length, parsed.get(0).fileSizeBytes());
        assertEquals(sum16, parsed.get(0).checksum16());
    }

    @Test
    void truncatesLongChineseNameWithoutBreakingGbkBoundary() {
        String longName = "中文超长机构投资者名称测试字段截断边界校验一二三四五六七八九十甲乙丙丁戊己庚辛";
        byte[] padded = OfdFixedCodec.padRightGbkBytes(longName, 15);
        assertEquals(15, padded.length);
        String restored = new String(padded, OfdFixedCodec.GBK);
        assertTrue(!restored.contains("\uFFFD"));
    }
}
