package com.sam.invest.settlement.channel;

/**
 * 通道划款结果。
 */
public record TransferResult(
        boolean success,
        String channelTxnNo,
        String message
) {

    public static TransferResult ok(String channelTxnNo) {
        return new TransferResult(true, channelTxnNo, "受理成功");
    }

    public static TransferResult fail(String message) {
        return new TransferResult(false, null, message);
    }
}
