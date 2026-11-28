package com.sam.invest.settlement.channel;

import com.sam.invest.common.util.SerialNoGenerator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.ThreadLocalRandom;

/**
 * 模拟银行通道：默认恒定成功；可配置失败率用于演练异常处理。
 *
 * <p>配置：settlement.bank-channel.mock.fail-rate（0~1，默认 0）
 */
@Component
public class MockBankChannel implements BankChannel {

    @Value("${settlement.bank-channel.mock.fail-rate:0}")
    private double failRate;

    @Override
    public String name() {
        return "mock";
    }

    @Override
    public TransferResult transfer(TransferInstruction instruction) {
        if (failRate > 0 && ThreadLocalRandom.current().nextDouble() < failRate) {
            return TransferResult.fail("模拟通道返回失败（fail-rate=" + failRate + "）");
        }
        // 通道流水号：MOCK + yyMMdd + 4 位随机
        String txnNo = "MOCK" + SerialNoGenerator.datePrefix()
                + String.format("%04d", ThreadLocalRandom.current().nextInt(10000));
        return TransferResult.ok(txnNo);
    }
}
