package com.sam.invest.trade.service.port;

import com.sam.invest.product.dal.dataobject.ProductDO;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 交易域对持仓域的端口契约（打破 sam-trade → sam-holding 编译依赖循环，由 sam-holding 提供实现）。
 */
public interface TradeHoldingPort {

    /** 查询客户×产品持仓快照（总份额、在途冻结份额、可用份额、是否曾持有） */
    HoldingSnapshot getSnapshot(Long customerId, Long productId);

    /**
     * 赎回下单前原子校验并冻结在途份额（内部以 SELECT ... FOR UPDATE 串行化）。
     *
     * @throws com.sam.invest.common.exception.ServiceException 可用份额不足或违反最低赎回/保留份额时抛出
     */
    void freezeForRedeem(Long customerId, Long productId,
                         BigDecimal freezeShares, BigDecimal minRedeemShares, BigDecimal minHoldingShares);

    /**
     * 一键全额清仓：行锁下原子冻结全部剩余可用份额并返回实际冻结份数（自动豁免最低保留约束）。
     */
    BigDecimal freezeFullAvailableForRedeem(Long customerId, Long productId);

    /** 赎回撤单解冻在途份额 */
    void unfreezeForRedeem(Long customerId, Long productId, BigDecimal unfreezeShares);

    /** 按 FIFO 持仓批次试算赎回费用与是否触发惩罚性费率 */
    RedeemFeeEstimate estimateRedeemFee(ProductDO product, Long customerId,
                                        Long amountFen, BigDecimal redeemShares, LocalDate refDate);

    /** 查询指定产品全市场持仓总份额（巨额赎回阈值核算用） */
    BigDecimal getProductTotalShares(Long productId);

    record HoldingSnapshot(BigDecimal totalShares, BigDecimal frozenShares,
                           BigDecimal availableShares, boolean hasEverHeld) {
        public static HoldingSnapshot empty() {
            return new HoldingSnapshot(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false);
        }
    }

    record RedeemFeeEstimate(BigDecimal effectiveRate, Long feeFen, Long payoutFen,
                             boolean punitiveTriggered, String feeRemark) {
    }
}
