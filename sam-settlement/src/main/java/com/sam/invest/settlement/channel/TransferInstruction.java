package com.sam.invest.settlement.channel;

/**
 * 划款指令（发往银行通道）。金额单位：分。
 */
public record TransferInstruction(
        String billNo,
        Long customerId,
        String customerName,
        String bankName,
        String bankAccountNo,
        Long amount
) {
}
