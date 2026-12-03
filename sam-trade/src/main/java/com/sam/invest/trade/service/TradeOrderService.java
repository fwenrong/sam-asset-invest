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
}
