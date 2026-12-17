package com.sam.invest.settlement.gateway;

import com.sam.invest.settlement.dal.dataobject.BankGatewayChannelDO;
import com.sam.invest.settlement.dal.dataobject.BankGatewayTxnDO;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import javax.net.ssl.SSLContext;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class GatewayProtocolsAndCryptoTest {

    @Test
    void cmbXmlAdapterEncodesAndParsesTransferAndQuery() throws Exception {
        AtomicReference<String> captured = new AtomicReference<>();
        HttpServer srv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        srv.createContext("/cmb/xml", ex -> {
            try (InputStream in = ex.getRequestBody()) {
                captured.set(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            String req = captured.get();
            String resp;
            if (req.contains("<FUNNAM>NTQRYEBP</FUNNAM>")) {
                resp = "<CMBSDKPGK><INFO><RETCOD>0</RETCOD><ERRMSG></ERRMSG></INFO>"
                        + "<NTQRYEBZ><REQNBR>CMB-REQ-001</REQNBR><RTNFLG>B</RTNFLG><ERRMSG>跨行账号冻结退票</ERRMSG></NTQRYEBZ></CMBSDKPGK>";
            } else {
                resp = "<CMBSDKPGK><INFO><RETCOD>0</RETCOD><ERRMSG></ERRMSG></INFO>"
                        + "<SDKPAYRTZ><REQNBR>CMB-REQ-001</REQNBR><STSCOD>OPR</STSCOD><RTNFLG></RTNFLG></SDKPAYRTZ></CMBSDKPGK>";
            }
            byte[] bytes = resp.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        });
        srv.start();
        try {
            SamGatewayProperties props = new SamGatewayProperties();
            SamGatewayProperties.ChannelSecretConfig sec = new SamGatewayProperties.ChannelSecretConfig();
            sec.setLoginName("SAM_CMB_USER");
            sec.setWebhookSecret("cmb-test-secret");
            props.getChannels().put("cmb-direct", sec);

            GatewayHttpSupport support = new GatewayHttpSupport(props);
            CmbDirectGatewayAdapter adapter = new CmbDirectGatewayAdapter(support);

            BankGatewayChannelDO ch = new BankGatewayChannelDO();
            ch.setChannelCode("cmb-direct");
            ch.setProviderType("CMB_H2H");
            ch.setAsyncMode(1);
            ch.setEndpointUrl("http://127.0.0.1:" + srv.getAddress().getPort());

            BankGatewayTxnDO txn = new BankGatewayTxnDO();
            txn.setGatewayTxnNo("GW26121600000001");
            txn.setBizType("BILL_PAYOUT");
            txn.setAmount(12345L);
            txn.setOurAccountNo("7559001122");
            txn.setBankAccountNo("6222021234567890");
            txn.setCustomerName("测试客户");
            txn.setBankName("招商银行");
            txn.setRemark("赎回划款");

            BankGatewayAdapter.GatewaySubmitResult sub = adapter.submitTransfer(
                    new BankGatewayAdapter.GatewaySubmitRequest(ch, txn, null));
            assertTrue(sub.accepted());
            assertEquals("PROCESSING", sub.resultStatus());
            assertEquals("CMB-REQ-001", sub.providerTxnNo());
            assertTrue(captured.get().contains("<FUNNAM>DCPAYMNT</FUNNAM>"));
            assertTrue(captured.get().contains("<TRSAMT>123.45</TRSAMT>"));

            txn.setProviderTxnNo(sub.providerTxnNo());
            BankGatewayAdapter.GatewayQueryResult q = adapter.queryStatus(ch, txn);
            assertEquals("BOUNCED", q.status());
            assertTrue(q.failReason().contains("退票"));
        } finally {
            srv.stop(0);
        }
    }

    @Test
    void icbcH2hAdapterEncodesAndParses() throws Exception {
        AtomicReference<String> captured = new AtomicReference<>();
        HttpServer srv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        srv.createContext("/icbc/h2h", ex -> {
            try (InputStream in = ex.getRequestBody()) {
                captured.set(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            String resp = "<CMS><eb><pub><RetCode>0</RetCode><RetMsg>OK</RetMsg></pub>"
                    + "<out><SerialNo>ICBC-9988</SerialNo><Result>7</Result></out></eb></CMS>";
            byte[] bytes = resp.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        });
        srv.start();
        try {
            SamGatewayProperties props = new SamGatewayProperties();
            SamGatewayProperties.ChannelSecretConfig sec = new SamGatewayProperties.ChannelSecretConfig();
            sec.setCorpNo("CIS-888");
            sec.setLoginName("CERT-01");
            sec.setWebhookSecret("icbc-secret");
            props.getChannels().put("icbc-direct", sec);

            IcbcH2hGatewayAdapter adapter = new IcbcH2hGatewayAdapter(new GatewayHttpSupport(props));
            BankGatewayChannelDO ch = new BankGatewayChannelDO();
            ch.setChannelCode("icbc-direct");
            ch.setProviderType("ICBC_H2H");
            ch.setAsyncMode(0);
            ch.setEndpointUrl("http://127.0.0.1:" + srv.getAddress().getPort());

            BankGatewayTxnDO txn = new BankGatewayTxnDO();
            txn.setGatewayTxnNo("GW26121600000002");
            txn.setBizType("BILL_PAYOUT");
            txn.setAmount(50000L);
            txn.setCustomerName("李四");
            txn.setBankAccountNo("6222000011112222");

            BankGatewayAdapter.GatewaySubmitResult res = adapter.submitTransfer(
                    new BankGatewayAdapter.GatewaySubmitRequest(ch, txn, null));
            assertTrue(res.accepted());
            assertEquals("FINAL_SUCCESS", res.resultStatus());
            assertEquals("ICBC-9988", res.providerTxnNo());
            assertTrue(captured.get().contains("<CIS>CIS-888</CIS>"));
            assertTrue(captured.get().contains("<TotalAmt>50000</TotalAmt>"));
        } finally {
            srv.stop(0);
        }
    }

    @Test
    void alipaySortedRsa2AndAesGcmVerify4AndPkcs12Cert(@TempDir Path tempDir) throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair kp = kpg.generateKeyPair();
        String privB64 = Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded());
        String pubB64 = Base64.getEncoder().encodeToString(kp.getPublic().getEncoded());

        Map<String, String> params = new LinkedHashMap<>();
        params.put("notify_id", "NTF-001");
        params.put("out_biz_no", "GW26121600000003");
        params.put("status", "SUCCESS");
        params.put("sign_type", "RSA2");
        String canonicalForCallback = GatewayCryptoUtil.canonicalSortedQuery(params, false);
        String sign = GatewayCryptoUtil.signRsaSha256(privB64, canonicalForCallback);
        params.put("sign", sign);

        assertTrue(GatewayCryptoUtil.verifySortedParamsRsa2(pubB64, params, sign));
        assertFalse(GatewayCryptoUtil.verifySortedParamsRsa2(pubB64, params, sign + "x"));

        // AES-GCM 敏感字段加解密闭环 + UnionPayVerify4 提交参数测试
        String key = "unionpay-aes256-test-key";
        String enc = GatewayCryptoUtil.aesGcmEncryptBase64(key, "11010119900101123X");
        assertNotEquals("11010119900101123X", enc);
        assertEquals("11010119900101123X", GatewayCryptoUtil.aesGcmDecryptBase64(key, enc));

        SamGatewayProperties props = new SamGatewayProperties();
        SamGatewayProperties.ChannelSecretConfig upSec = new SamGatewayProperties.ChannelSecretConfig();
        upSec.setCipherKey(key);
        upSec.setWebhookSecret("up-sec");
        props.getChannels().put("unionpay-verify4", upSec);
        AtomicReference<String> upBody = new AtomicReference<>();
        HttpServer upSrv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upSrv.createContext("/unionpay/verify4", ex -> {
            try (InputStream in = ex.getRequestBody()) {
                upBody.set(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            byte[] bytes = "{\"respCode\":\"00\",\"traceNo\":\"UP-TRACE-1\"}".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        });
        upSrv.start();
        try {
            UnionPayVerify4GatewayAdapter upAdapter = new UnionPayVerify4GatewayAdapter(
                    new GatewayHttpSupport(props), JsonMapper.builder().build());
            BankGatewayChannelDO ch = new BankGatewayChannelDO();
            ch.setChannelCode("unionpay-verify4");
            ch.setProviderType("UNIONPAY_VERIFY4");
            ch.setEndpointUrl("http://127.0.0.1:" + upSrv.getAddress().getPort());
            BankGatewayAdapter.FourFactorResult fRes = upAdapter.verifyFourFactor(new BankGatewayAdapter.FourFactorRequest(
                    ch, "张三", "ID_CARD", "11010119900101123X", "中国工商银行", "6222021234567890", "13800138000"));
            assertTrue(fRes.passed());
            assertEquals("UP-TRACE-1", fRes.traceNo());
            assertTrue(upBody.get().contains("AES_256_GCM"));
            assertFalse(upBody.get().contains("11010119900101123X"));
        } finally {
            upSrv.stop(0);
        }

        // PKCS12 证书加载与到期检查（借助 JDK 自带 keytool 生成真实 mTLS 证书）
        Path p12 = tempDir.resolve("client.p12");
        String keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
        Process proc = new ProcessBuilder(
                keytool, "-genkeypair", "-alias", "sam-client", "-keyalg", "RSA", "-keysize", "2048",
                "-storetype", "PKCS12", "-keystore", p12.toString(), "-storepass", "changeit",
                "-dname", "CN=sam-gateway-test,O=SAM", "-validity", "365"
        ).redirectErrorStream(true).start();
        int exit = proc.waitFor();
        assertEquals(0, exit, "keytool failed: " + new String(proc.getInputStream().readAllBytes()));
        assertTrue(Files.exists(p12));

        GatewayCryptoUtil.CertInspectResult info = GatewayCryptoUtil.inspectKeyStore(p12.toString(), "changeit", "PKCS12");
        assertTrue(info.configured());
        assertTrue(info.valid());
        assertNotNull(info.subject());
        assertTrue(info.daysRemaining() != null && info.daysRemaining() > 300);

        SSLContext ssl = GatewayCryptoUtil.buildSslContext(p12.toString(), "changeit", "PKCS12",
                p12.toString(), "changeit", "PKCS12");
        assertNotNull(ssl);
    }
}
