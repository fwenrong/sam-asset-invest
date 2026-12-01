package com.sam.invest.settlement.channel;

import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.common.util.SerialNoGenerator;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 模拟银行通道：默认恒定成功；可配置失败率用于演练异常处理。
 *
 * <p>使用 {@link SerialService} 生成全局唯一通道流水号（8 位），彻底消除原 4 位随机数
 * 在高并发下生日悖论碰撞导致的出金流水静默丢单风险。
 *
 * <p>配置：settlement.bank-channel.mock.fail-rate（0~1，默认 0）
 */
@Component
public class MockBankChannel implements BankChannel {

    @Value("${settlement.bank-channel.mock.fail-rate:0}")
    private double failRate;

    private final SerialService serialService;

    public MockBankChannel() {
        this.serialService = null;
    }

    @Autowired
    public MockBankChannel(ObjectProvider<SerialService> serialServiceProvider) {
        this.serialService = serialServiceProvider.getIfAvailable();
    }

    @Override
    public String name() {
        return "mock";
    }

    @Override
    public TransferResult transfer(TransferInstruction instruction) {
        if (failRate > 0 && ThreadLocalRandom.current().nextDouble() < failRate) {
            return TransferResult.fail("模拟通道返回失败（fail-rate=" + failRate + "）");
        }
        String txnNo;
        if (serialService != null) {
            txnNo = "MOCK" + SerialNoGenerator.datePrefix()
                    + serialService.nextFormatted(serialService.dateKey("MOCK"), 8);
        } else {
            txnNo = "MOCK" + SerialNoGenerator.datePrefix()
                    + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        }
        return TransferResult.ok(txnNo);
    }
}
