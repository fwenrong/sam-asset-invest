package com.sam.invest.trade.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.trade.controller.vo.OrderCancelReqVO;
import com.sam.invest.trade.controller.vo.OrderCreateReqVO;
import com.sam.invest.trade.controller.vo.OrderPageReqVO;
import com.sam.invest.trade.controller.vo.OrderPreviewRespVO;
import com.sam.invest.trade.controller.vo.OrderRespVO;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.enums.OrderActionEnum;
import com.sam.invest.trade.enums.OrderStatusEnum;

import java.util.List;

/**
 * 交易订单服务：下单、撤单、状态机推进（供清算/TA 模块调用）。
 */
public interface TradeOrderService {

    OrderRespVO createOrder(OrderCreateReqVO reqVO);

    /** 下单前实时试算与风控预检（适当性 / 限额 / 资金与份额 / 阶梯与惩罚费率） */
    OrderPreviewRespVO previewOrder(OrderCreateReqVO reqVO);

    void cancelOrder(OrderCancelReqVO reqVO);

    PageResult<OrderRespVO> getOrderPage(OrderPageReqVO pageReqVO);

    /** 订单详情（含状态时间线） */
    OrderRespVO getOrderDetail(Long id);

    /** 状态机推进：M3 清算（缴款/返款）与 M4 TA（确认/登记）通过此方法驱动订单 */
    TradeOrderDO advanceStatus(Long orderId, OrderActionEnum action, String operator, String remark);

    /** 供清算/TA 模块按 ID 取订单（存在性校验） */
    TradeOrderDO getValidOrder(Long id);

    /** 按 ID 批量取订单 */
    List<TradeOrderDO> getOrderListByIds(List<Long> ids);

    /** 按状态（可选业务类型）查询订单，供清算/TA 批处理扫描 */
    List<TradeOrderDO> findOrdersByStatus(com.sam.invest.trade.enums.OrderStatusEnum status, Integer bizType);

    /** 按状态游标扫描订单（id > afterId，上限 limit），供千万级批处理分块拉取 */
    List<TradeOrderDO> findOrdersByStatusAfterId(OrderStatusEnum status, Integer bizType, Long afterId, int limit);

    /** TA 确认后回填确认信息（份额/净值/费用/适用费率与说明），仅限 CONFIRMED 之后状态 */
    void updateConfirmInfo(Long orderId, java.math.BigDecimal shares, java.math.BigDecimal nav,
                           java.lang.Long fee, java.math.BigDecimal appliedFeeRate, String feeRemark);

    /** 赎回确认后按净额更新订单金额（返款额 = 金额 - 费用，分） */
    void updateOrderAmount(Long orderId, java.lang.Long amount);

    /** 适当性越级冷静期人工回访确认（pass=true 放行确认，false 无损退款撤销） */
    OrderRespVO confirmCallback(Long orderId, boolean pass, String remark);

    /** 巨额赎回：更新订单顺延日期与巨额标记 */
    void markOrderHugeDeferred(Long orderId, java.time.LocalDate newApplyDate, java.time.LocalDate newConfirmDate,
                               Integer hugeFlag, String operator, String logRemark);

    /** 巨额赎回按比例确认：释放剩余冻结份额或生成顺延子单 */
    TradeOrderDO splitDeferredRedeemOrder(TradeOrderDO sourceOrder, java.math.BigDecimal deferredShares,
                                          java.time.LocalDate targetTradeDate, String operator);

    /** 查询指定产品已缴款认购订单列表（基金成立折算/募集失败退款用） */
    List<TradeOrderDO> findPaidSubscriptions(Long productId);

    /** 查询指定产品所有待处理 SUBMIT 订单（募集失败撤单 / 发起清盘清理未缴款单） */
    List<TradeOrderDO> findSubmitOrdersByProduct(Long productId);

    /** 查询指定产品尚未结束（SUBMIT/PAID/CONFIRMED）的在途订单（产品清盘前校验用） */
    List<TradeOrderDO> findNonFinalOrdersByProduct(Long productId);

    /** 募集失败单笔自动撤单解冻（按 REQUIRES_NEW 隔离执行，适用于 SUBMIT 订单） */
    void cancelOrderNewTx(Long orderId, String reason, String operator);

    /** 募集失败已缴款认购单标记退款取消（PAID → CANCELLED，记录取消原因与日志） */
    void markRaiseFailRefunded(Long orderId, String operator, String remark);

    /** 查询指定产品某受理日待确认普通赎回订单与净赎回份额统计 */
    List<TradeOrderDO> findDaySubmitRedeems(Long productId, java.time.LocalDate applyDate);

    java.math.BigDecimal sumDayRedeemShares(Long productId, java.time.LocalDate applyDate);

    java.lang.Long sumDayPurchaseAmountByProduct(Long productId, java.time.LocalDate applyDate);

    /** 查询超时未缴款的申购订单（SUBMIT 且 create_time <= cutoff） */
    List<TradeOrderDO> findTimeoutUnpaidOrders(java.time.LocalDateTime cutoffTime, int limit);

    /** 红冲调账：将已确认/已登记/已完成的订单标记冲正（→ CANCELLED）并写入冲正日志 */
    void markOrderReversed(Long orderId, String operator, String remark);

    /** 按订单号查询订单（可能为空） */
    TradeOrderDO getByOrderNo(String orderNo);
}
