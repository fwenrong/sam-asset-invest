package com.sam.invest.settlement.gateway;

import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GatewayCryptoUtilTest {

    @Test
    void hmacAndRsaSignVerify() throws Exception {
        String ts = "1730000000";
        String body = "{\"gatewayTxnNo\":\"GW26121100000001\",\"status\":\"SUCCESS\"}";
        String secret = "test-secret-key";
        String sig = GatewayCryptoUtil.hmacSha256Hex(secret, ts + "\n" + body);
        assertTrue(GatewayCryptoUtil.verifyHmacSha256(secret, ts, body, "sha256=" + sig));
        assertFalse(GatewayCryptoUtil.verifyHmacSha256(secret, ts, body + "x", sig));

        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair kp = kpg.generateKeyPair();
        String privB64 = Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded());
        String pubB64 = Base64.getEncoder().encodeToString(kp.getPublic().getEncoded());

        String rsaSig = GatewayCryptoUtil.signRsaSha256(privB64, ts + "\n" + body);
        assertTrue(GatewayCryptoUtil.verifyRsaSha256(pubB64, ts, body, "rsa2=" + rsaSig));
        assertFalse(GatewayCryptoUtil.verifyRsaSha256(pubB64, ts, body + "tamper", rsaSig));
    }

    @Test
    void luhnAndCertNoChecksum() {
        assertTrue(GatewayCryptoUtil.isValidBankCardLuhn("6222021001000004")); // valid Luhn 16-digit card
        assertFalse(GatewayCryptoUtil.isValidBankCardLuhn("1234567890123456"));
        assertTrue(GatewayCryptoUtil.isValidCertNo("ID_CARD", "11010519491231002X"));
        assertFalse(GatewayCryptoUtil.isValidCertNo("ID_CARD", "110105194912310021"));
    }
}
