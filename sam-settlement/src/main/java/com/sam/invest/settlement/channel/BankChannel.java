package com.sam.invest.settlement.channel;

/**
 * 银行划款通道抽象。
 *
 * <p>生产接入方式：实现本接口并注册为 Spring Bean（如「工行直联」「银企直联」），
 * 通过配置选择启用通道；清算划款流程不变，仅替换通道实现。
 * MVP 阶段内置 {@link MockBankChannel}（模拟通道）验证整条链路。
 */
public interface BankChannel {

    /** 通道名称（落库 settlement_bill.channel_name） */
    String name();

    /** 发起划款；失败返回 success=false，单据保持待划款状态 */
    TransferResult transfer(TransferInstruction instruction);
}
