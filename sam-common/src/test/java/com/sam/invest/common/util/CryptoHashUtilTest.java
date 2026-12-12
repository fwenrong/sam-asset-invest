package com.sam.invest.common.util;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CryptoHashUtilTest {

    @Test
    void sha256HmacAndCsvSafeExport() {
        String h1 = CryptoHashUtil.sha256Hex("sam-invest");
        String h2 = CryptoHashUtil.sha256Hex("sam-invest");
        assertEquals(64, h1.length());
        assertEquals(h1, h2);

        String sig = CryptoHashUtil.hmacSha256Hex("secret-1", "1700000000\n{\"ok\":true}");
        assertEquals(64, sig.length());

        String csvLine = CryptoHashUtil.toCsvLine(List.of("EX001", "=cmd|'/C calc'!A0", "-123.45", "张三,VIP"));
        assertTrue(csvLine.contains("'=cmd"));
        assertTrue(csvLine.contains("-123.45"));
        assertTrue(csvLine.contains("\"张三,VIP\""));

        byte[] bom = CryptoHashUtil.toUtf8BomBytes(csvLine);
        assertEquals((byte) 0xEF, bom[0]);
        assertEquals((byte) 0xBB, bom[1]);
        assertEquals((byte) 0xBF, bom[2]);
        assertTrue(new String(bom, 3, bom.length - 3, StandardCharsets.UTF_8).startsWith("EX001"));
    }
}
