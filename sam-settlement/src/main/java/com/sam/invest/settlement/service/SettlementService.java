package com.sam.invest.settlement.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.dal.dataobject.SettlementBounceReversalDO;

import java.util.Map;

/**
 * 资金清算服务。
 */
public interface SettlementService {

    /**
     * 为「待缴款」的申购订单补齐缴款单（幂等：已有缴款单的订单跳过）。
     * 清算页加载时调用，使申购下单后的缴款单自动出现（MVP 无事件机制，采用惰性生成）。
     *
     * @return 本次新生成的缴款单数量
     */
    int ensurePurchaseBills();

    /** 缴款到账确认：缴款单 PENDING → ARRIVED，联动申购订单 SUBMIT → PAID */
    void confirmArrival(Long billId);

    /** 返款执行划款（默认路由通道） */
    void executeTransfer(Long billId);

    /** 返款执行划款（指定资金网关通道：支持同步即时与异步 PROCESSING） */
    void executeTransfer(Long billId, String channelCode);

    /** 申购缴款发起银行代扣（支持同步即时与异步 PROCESSING） */
    void executeWithhold(Long billId, String channelCode);

    /** 返款到账确认：返款单 TRANSFERRED/PROCESSING → COMPLETED，联动赎回订单 CONFIRMED → COMPLETED */
    void confirmPayoutArrival(Long billId);

    /** 资金网关异步回调/查证成功终态推进 */
    void completeBillFromGateway(Long billId, String providerTxnNo, String source);

    /** 资金网关异步退票/失败或跨日已终态退票回退并自动生成冲正凭证 */
    default void bounceBillFromGateway(Long billId, String failReason) {
        bounceBillFromGateway(billId, failReason, "GATEWAY");
    }

    /** 带来源标记的退票冲正（覆盖 PROCESSING / TRANSFERRED / COMPLETED 跨日退票） */
    SettlementBounceReversalDO bounceBillFromGateway(Long billId, String failReason, String bounceChannel);

    /** 重试因客户余额不足挂起的跨日退票资金追回 */
    SettlementBounceReversalDO retryBounceClawback(Long reversalId);

    /** 退票冲正凭证分页查询 */
    PageResult<SettlementBounceReversalDO> getBounceReversalPage(String status, String keyword, int pageNo, int pageSize);

    /** 供 TA/分红模块调用：为已确认订单生成返款单（幂等） */
    SettlementBillDO createRedeemBill(Long orderId, Long dividendDetailId);

    /** 供分红模块调用：为现金分红明细生成返款单（幂等，按明细 ID 去重；金额单位：分；productId 用于填充产品专户） */
    SettlementBillDO createDividendBill(Long dividendDetailId, Long customerId, String customerName,
                                        java.lang.Long productId, java.lang.Long amount);

    /** 供 TA 募集失败流程调用：对已缴款认购单在独立事务内执行本息自动退款入账、生成退款凭证并流转订单状态（幂等） */
    boolean refundPaidRaiseOrderNewTx(Long orderId, Long refundAmountFen, Long interestFen,
                                       String reason, String operator);

    /** 供 TA 产品清盘流程调用：为持有人清盘确认记录生成待划款清算单（幂等） */
    SettlementBillDO createLiquidationPayoutBill(Long customerId, String customerName, Long productId,
                                           String orgCode, String confirmNo, Long amountFen,
                                           String remark, String operator);

    /** 供 TA 产品费用划付调用：按月/季汇总生成应付管理费/托管费/销售服务费划款清算单（source_type=4，幂等） */
    SettlementBillDO createProductFeePayoutBill(Long productId, String orgCode, String payeeName,
                                                String payeeBankName, String payeeAccountNo,
                                                String feeBatchNo, Long amountFen,
                                                String remark, String operator);

    /** 单据分页 */
    PageResult<SettlementBillDO> getBillPage(Integer bizType, String status, String keyword, int pageNo, int pageSize);

    /** 清算汇总 KPI：缴款/返款各状态金额与笔数 */
    Map<String, Object> getSummary();

    /** 冲正撤单作废关联待处理清算单据 */
    void cancelPendingBillsByOrderId(Long orderId, String reason);

    /** 查询订单关联的返款单 */
    SettlementBillDO getRedeemBillByOrderId(Long orderId);

    /** 正式净值更正联动调整 PENDING 状态返款单金额（PROCESSING/TRANSFERRED/COMPLETED 不允许改写） */
    boolean adjustPendingRedeemBillAmount(Long orderId, Long newAmountFen, String reason);

    /** 查询单据详情（带机构权限校验） */
    SettlementBillDO getBillDetail(Long billId);
}
