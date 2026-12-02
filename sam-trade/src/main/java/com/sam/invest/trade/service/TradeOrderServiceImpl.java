package com.sam.invest.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.common.util.SerialNoGenerator;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.service.CustomerService;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.trade.controller.vo.OrderCancelReqVO;
import com.sam.invest.trade.controller.vo.OrderCreateReqVO;
import com.sam.invest.trade.controller.vo.OrderLogRespVO;
import com.sam.invest.trade.controller.vo.OrderPageReqVO;
import com.sam.invest.trade.controller.vo.OrderRespVO;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.dal.dataobject.TradeOrderLogDO;
import com.sam.invest.trade.dal.mysql.TradeOrderLogMapper;
import com.sam.invest.trade.dal.mysql.TradeOrderMapper;
import com.sam.invest.trade.enums.ErrorCodeConstants;
import com.sam.invest.trade.enums.OrderActionEnum;
import com.sam.invest.trade.enums.OrderStatusEnum;
import com.sam.invest.trade.event.OrderCancelledEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem;

/**
 * 订单状态机实现。
 *
 * <p>并发安全：状态推进一律「update ... where status = 期望原态」，影响行数为 0 即视为
 * 状态已被其他操作者变更（重复确认/并发撤单），回滚并报错——这是幂等与防重的基础。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TradeOrderServiceImpl implements TradeOrderService {

    private static final int BIZ_TYPE_PURCHASE = 0;
    private static final int BIZ_TYPE_REDEEM = 1;

    private final TradeOrderMapper orderMapper;
    private final TradeOrderLogMapper orderLogMapper;
    private final CustomerService customerService;
    private final ProductService productService;
    private final SerialService serialService;
    private final TradeCalendarService tradeCalendarService;
    private final ApplicationEventPublisher eventPublisher;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public OrderRespVO createOrder(OrderCreateReqVO reqVO) {
        if (reqVO.getAmount() == null || reqVO.getAmount() <= 0) {
            throw ErrorCodeConstants.ORDER_AMOUNT_INVALID.exception();
        }
        // 幂等防重：同一 client_req_id 直接返回已建订单（网络重试/双击提交安全）
        if (StringUtils.hasText(reqVO.getClientReqId())) {
            TradeOrderDO existed = orderMapper.selectByClientReqId(reqVO.getClientReqId());
            if (existed != null) {
                return getOrderDetail(existed.getId());
            }
        }
        CustomerDO customer = customerService.getValidCustomer(reqVO.getCustomerId());
        if (customer.getStatus() != 0) {
            throw new ServiceException(400, "客户已冻结，禁止交易");
        }
        ProductDO product = productService.getValidProduct(reqVO.getProductId());
        if (reqVO.getBizType() == BIZ_TYPE_PURCHASE && product.getStatus() != 0) {
            throw new ServiceException(400, "该产品已暂停申购");
        }
        if (product.getStatus() == 2) {
            throw new ServiceException(400, "该产品清算中，禁止交易");
        }

        LocalDate today = LocalDate.now();
        LocalDate applyDate = tradeCalendarService.nextOrSameTradingDay(today);
        LocalDate confirmDate = tradeCalendarService.addTradingDays(applyDate, 1);

        TradeOrderDO order = new TradeOrderDO();
        order.setBizType(reqVO.getBizType());
        order.setCustomerId(customer.getId());
        order.setCustomerName(customer.getName());
        order.setProductId(product.getId());
        order.setProductCode(product.getProductCode());
        order.setProductName(product.getName());
        order.setAmount(reqVO.getAmount());
        order.setApplyDate(applyDate);
        order.setConfirmDate(confirmDate);
        order.setStatus(OrderStatusEnum.SUBMIT.name());
        order.setRemark(reqVO.getRemark());
        order.setClientReqId(reqVO.getClientReqId());
        order.setOrderNo(nextOrderNo(reqVO.getBizType()));
        try {
            orderMapper.insert(order);
        } catch (DuplicateKeyException ex) {
            // 并发同幂等键：另一请求已建单，返回既有订单
            if (StringUtils.hasText(reqVO.getClientReqId())) {
                TradeOrderDO existed = orderMapper.selectByClientReqId(reqVO.getClientReqId());
                if (existed != null) {
                    return getOrderDetail(existed.getId());
                }
            }
            throw ex;
        }

        String submitLogRemark = applyDate.equals(today)
                ? null
                : "非交易日受理，申请日顺延至下一交易日 " + applyDate;
        insertLog(order, null, OrderStatusEnum.SUBMIT, OrderActionEnum.SUBMIT, getUsernameOrSystem(), submitLogRemark);
        return getOrderDetail(order.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelOrder(OrderCancelReqVO reqVO) {
        TradeOrderDO order = getValidOrder(reqVO.getId());
        String operator = getUsernameOrSystem();
        // 定向设置撤单原因并推进状态（内部条件更新守卫防并发）
        TradeOrderDO updated = advanceStatusInternal(order, OrderActionEnum.CANCEL, operator, reqVO.getReason());
        if (StringUtils.hasText(reqVO.getReason())) {
            orderMapper.update(null, new LambdaUpdateWrapper<TradeOrderDO>()
                    .eq(TradeOrderDO::getId, updated.getId())
                    .set(TradeOrderDO::getCancelReason, reqVO.getReason()));
        }
        eventPublisher.publishEvent(new OrderCancelledEvent(
                updated.getId(), updated.getOrderNo(), updated.getBizType(), operator));
    }

    @Override
    public PageResult<OrderRespVO> getOrderPage(OrderPageReqVO pageReqVO) {
        Page<TradeOrderDO> page = orderMapper.selectPage(new Page<>(pageReqVO.getPageNo(), pageReqVO.getPageSize()),
                new LambdaQueryWrapper<TradeOrderDO>()
                        .eq(pageReqVO.getBizType() != null, TradeOrderDO::getBizType, pageReqVO.getBizType())
                        .eq(pageReqVO.getCustomerId() != null, TradeOrderDO::getCustomerId, pageReqVO.getCustomerId())
                        .eq(StringUtils.hasText(pageReqVO.getStatus()), TradeOrderDO::getStatus, pageReqVO.getStatus())
                        .and(StringUtils.hasText(pageReqVO.getKeyword()), w -> w
                                .like(TradeOrderDO::getCustomerName, pageReqVO.getKeyword())
                                .or().like(TradeOrderDO::getOrderNo, pageReqVO.getKeyword())
                                .or().like(TradeOrderDO::getProductName, pageReqVO.getKeyword()))
                        .ge(StringUtils.hasText(pageReqVO.getBeginDate()), TradeOrderDO::getApplyDate, pageReqVO.getBeginDate())
                        .le(StringUtils.hasText(pageReqVO.getEndDate()), TradeOrderDO::getApplyDate, pageReqVO.getEndDate())
                        .orderByDesc(TradeOrderDO::getId));
        return PageResult.of(page.getTotal(), page.getRecords().stream().map(this::toRespVO).toList());
    }

    @Override
    public OrderRespVO getOrderDetail(Long id) {
        TradeOrderDO order = getValidOrder(id);
        OrderRespVO vo = toRespVO(order);
        vo.setLogs(orderLogMapper.selectListByOrderId(id).stream().map(this::toLogVO).toList());
        return vo;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TradeOrderDO advanceStatus(Long orderId, OrderActionEnum action, String operator, String remark) {
        TradeOrderDO order = getValidOrder(orderId);
        return advanceStatusInternal(order, action, operator, remark);
    }

    private TradeOrderDO advanceStatusInternal(TradeOrderDO order, OrderActionEnum action, String operator, String remark) {
        Long orderId = order.getId();
        OrderStatusEnum from = OrderStatusEnum.valueOf(order.getStatus());
        OrderStatusEnum to = targetOf(order, from, action);

        // 条件更新做并发守卫：状态已被并发修改时影响行数为 0
        LambdaUpdateWrapper<TradeOrderDO> guard = new LambdaUpdateWrapper<TradeOrderDO>()
                .eq(TradeOrderDO::getId, orderId)
                .eq(TradeOrderDO::getStatus, from.name())
                .set(TradeOrderDO::getStatus, to.name())
                .set(TradeOrderDO::getUpdater, operator);
        int updated = orderMapper.update(null, guard);
        if (updated == 0) {
            log.warn("[advanceStatus] concurrent guard hit, orderId={}, action={}, from={}", orderId, action, from);
            throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception();
        }
        order.setStatus(to.name());
        insertLog(order, from, to, action, operator, remark);
        return order;
    }

    @Override
    public TradeOrderDO getValidOrder(Long id) {
        TradeOrderDO order = orderMapper.selectById(id);
        if (order == null) {
            throw ErrorCodeConstants.ORDER_NOT_EXISTS.exception();
        }
        return order;
    }

    @Override
    public List<TradeOrderDO> getOrderListByIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return orderMapper.selectList(new LambdaQueryWrapper<TradeOrderDO>().in(TradeOrderDO::getId, ids));
    }

    @Override
    public List<TradeOrderDO> findOrdersByStatus(OrderStatusEnum status, Integer bizType) {
        return orderMapper.selectList(new LambdaQueryWrapper<TradeOrderDO>()
                .eq(TradeOrderDO::getStatus, status.name())
                .eq(bizType != null, TradeOrderDO::getBizType, bizType)
                .orderByAsc(TradeOrderDO::getId));
    }

    @Override
    public List<TradeOrderDO> findOrdersByStatusAfterId(OrderStatusEnum status, Integer bizType, Long afterId, int limit) {
        return orderMapper.selectByStatusAfterId(status.name(), bizType, afterId, limit);
    }

    @Override
    public void updateConfirmInfo(Long orderId, BigDecimal shares, BigDecimal nav, Long fee) {
        // 定向列更新：禁止整实体回写（并发下会把读取时的旧 status 覆盖回去，破坏状态机）
        orderMapper.update(null, new LambdaUpdateWrapper<TradeOrderDO>()
                .eq(TradeOrderDO::getId, orderId)
                .set(TradeOrderDO::getShares, shares)
                .set(TradeOrderDO::getNav, nav)
                .set(TradeOrderDO::getFee, fee)
                .set(TradeOrderDO::getUpdater, getUsernameOrSystem()));
    }

    @Override
    public void updateOrderAmount(Long orderId, Long amount) {
        orderMapper.update(null, new LambdaUpdateWrapper<TradeOrderDO>()
                .eq(TradeOrderDO::getId, orderId)
                .set(TradeOrderDO::getAmount, amount)
                .set(TradeOrderDO::getUpdater, getUsernameOrSystem()));
    }

    /** 状态机转移表：action × bizType → 目标状态 */
    private OrderStatusEnum targetOf(TradeOrderDO order, OrderStatusEnum from, OrderActionEnum action) {
        boolean purchase = order.getBizType() == BIZ_TYPE_PURCHASE;
        return switch (action) {
            case SUBMIT -> OrderStatusEnum.SUBMIT;
            case PAY_CONFIRM -> {
                if (!purchase || from != OrderStatusEnum.SUBMIT) {
                    throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception();
                }
                yield OrderStatusEnum.PAID;
            }
            case SHARE_CONFIRM -> {
                if (purchase && from == OrderStatusEnum.PAID
                        || !purchase && from == OrderStatusEnum.SUBMIT) {
                    yield OrderStatusEnum.CONFIRMED;
                }
                throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception();
            }
            case REGISTER -> {
                if (!purchase || from != OrderStatusEnum.CONFIRMED) {
                    throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception();
                }
                yield OrderStatusEnum.REGISTERED;
            }
            case PAYOUT_DONE -> {
                if (purchase || from != OrderStatusEnum.CONFIRMED) {
                    throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception();
                }
                yield OrderStatusEnum.COMPLETED;
            }
            case CANCEL -> {
                if (from.isFinal()) {
                    throw ErrorCodeConstants.ORDER_ALREADY_FINAL.exception();
                }
                // 资金已到账（PAID）或已进入份额确认/扣仓（CONFIRMED）禁止直接撤单，防止资金/份额悬空
                if (from != OrderStatusEnum.SUBMIT) {
                    throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception();
                }
                yield OrderStatusEnum.CANCELLED;
            }
        };
    }

    /** 订单号：SG/SH + yyMMdd + 8 位流水（号段服务原子发号，支撑每日千万级单量） */
    private String nextOrderNo(int bizType) {
        String prefix = (bizType == BIZ_TYPE_PURCHASE ? "SG" : "SH") + SerialNoGenerator.datePrefix();
        return prefix + serialService.nextFormatted(prefix, 8);
    }

    private void insertLog(TradeOrderDO order, OrderStatusEnum from, OrderStatusEnum to,
                           OrderActionEnum action, String operator, String remark) {
        TradeOrderLogDO logDO = new TradeOrderLogDO();
        logDO.setOrderId(order.getId());
        logDO.setOrderNo(order.getOrderNo());
        logDO.setFromStatus(from == null ? null : from.name());
        logDO.setToStatus(to.name());
        logDO.setAction(action.getCode());
        logDO.setOperator(operator);
        logDO.setRemark(remark);
        orderLogMapper.insert(logDO);
    }

    private OrderRespVO toRespVO(TradeOrderDO order) {
        OrderRespVO vo = new OrderRespVO();
        vo.setId(order.getId());
        vo.setOrderNo(order.getOrderNo());
        vo.setBizType(order.getBizType());
        vo.setCustomerId(order.getCustomerId());
        vo.setCustomerName(order.getCustomerName());
        vo.setProductId(order.getProductId());
        vo.setProductCode(order.getProductCode());
        vo.setProductName(order.getProductName());
        vo.setApplyDate(order.getApplyDate());
        vo.setConfirmDate(order.getConfirmDate());
        vo.setAmount(order.getAmount());
        vo.setShares(order.getShares());
        vo.setNav(order.getNav());
        vo.setFee(order.getFee());
        vo.setStatus(order.getStatus());
        // SUBMIT 在申购链路叫「待缴款」，在赎回链路叫「待确认」
        if (order.getStatus().equals(OrderStatusEnum.SUBMIT.name())) {
            vo.setStatusLabel(order.getBizType() == BIZ_TYPE_REDEEM ? "待确认" : "待缴款");
        } else {
            vo.setStatusLabel(OrderStatusEnum.valueOf(order.getStatus()).getLabel());
        }
        vo.setCancelReason(order.getCancelReason());
        vo.setRemark(order.getRemark());
        vo.setCreateTime(order.getCreateTime());
        vo.setUpdateTime(order.getUpdateTime());
        return vo;
    }

    private OrderLogRespVO toLogVO(TradeOrderLogDO logDO) {
        OrderLogRespVO vo = new OrderLogRespVO();
        vo.setId(logDO.getId());
        vo.setFromStatus(logDO.getFromStatus());
        vo.setToStatus(logDO.getToStatus());
        vo.setAction(logDO.getAction());
        vo.setOperator(logDO.getOperator());
        vo.setRemark(logDO.getRemark());
        vo.setCreateTime(logDO.getCreateTime());
        return vo;
    }
}
