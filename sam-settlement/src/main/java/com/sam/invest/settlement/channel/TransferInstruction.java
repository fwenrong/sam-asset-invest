package com.sam.invest.settlement.channel;

import java.math.BigDecimal;

/**
 * 划款指令（发往银行通道）。
 */
public record TransferInstruction(
        String billNo,
        Long customerId,
        String customerName,
        String bankName,
        String bankAccountNo,
        BigDecimal amount
) {
}
