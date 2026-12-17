package com.sam.invest.settlement.service.port;

/**
 * 产品费用划付核销端口（由 sam-ta 实现并注入，保持 sam-settlement → sam-ta 零反向依赖）。
 */
public interface ProductFeeSettledPort {

    /** 划款单完成后核销关联费用计提记录：PAYING/ACCRUED -> SETTLED */
    void markFeeAccrualsSettled(String billNo, String feeBatchNo, String operator);

    /** 费用划付跨日退票冲正：SETTLED -> PAYING（清除核销时间以便重划） */
    int revertFeeAccrualsFromBounce(String billNo, String operator);
}
