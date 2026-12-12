package com.sam.invest.ta.service.manager;

import com.sam.invest.ta.dal.dataobject.EodBatchLogDO;
import com.sam.invest.ta.dal.mysql.EodBatchLogMapper;
import com.sam.invest.trade.controller.vo.OrderCancelReqVO;
import com.sam.invest.trade.service.TradeOrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 日终批处理原子事务 Manager：承载超时撤单单笔 REQUIRES_NEW 隔离及批次执行日志落库。
 */
@Component
@RequiredArgsConstructor
public class EodBatchManager {

    private final TradeOrderService tradeOrderService;
    private final EodBatchLogMapper batchLogMapper;

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void cancelUnpaidOrderNewTx(Long orderId, int hours) {
        OrderCancelReqVO cancelReq = new OrderCancelReqVO();
        cancelReq.setId(orderId);
        cancelReq.setReason("日终批处理：超过 " + hours + "h 未缴款自动撤单解冻");
        tradeOrderService.cancelOrder(cancelReq);
    }

    @Transactional(rollbackFor = Exception.class)
    public EodBatchLogDO insertLogAtomically(EodBatchLogDO logDO) {
        batchLogMapper.insert(logDO);
        return logDO;
    }
}
