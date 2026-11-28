package com.sam.invest.settlement.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.settlement.controller.flow.vo.FlowCreateReqVO;
import com.sam.invest.settlement.controller.flow.vo.FlowPageReqVO;
import com.sam.invest.settlement.dal.dataobject.BankTransactionDO;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;

/**
 * 银行流水服务：流水登记、出金流水自动匹配返款单、人工匹配。
 *
 * <p>匹配闭环：流水落库 → 自动匹配（金额 + 本方账户 + 方向）→ 命中即调用
 * 清算服务确认到账（单据 COMPLETED、订单联动 COMPLETED）；未命中保持
 * UNMATCHED，由清算岗人工匹配。
 */
public interface BankTransactionService {

    /** 流水分页 */
    PageResult<BankTransactionDO> getFlowPage(FlowPageReqVO pageReqVO);

    /** 人工登记银行流水（登记出金流水后自动尝试匹配） */
    Long recordManual(FlowCreateReqVO reqVO);

    /** 划款通道回执落库：登记出金流水并自动尝试匹配（须在划款事务内调用） */
    void recordOutflow(SettlementBillDO bill, String channelTxnNo, String channelName);

    /** 人工匹配：出金流水 ↔ TRANSFERRED 返款单（金额一致校验），成功即确认到账 */
    void manualMatch(Long txnId, Long billId);
}
