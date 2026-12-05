package com.sam.invest.trade.service.port;

import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 货币基金 T+0 快速赎回确认与实时垫资端口（定义于 sam-trade，由 sam-ta 实现，打破编译环）。
 */
public interface TradeFastRedeemPort {

    FastRedeemOutcome executeFastRedeem(TradeOrderDO order, ProductDO product, Long fundAccountId,
                                        BigDecimal shares, LocalDate applyDate, String operator);

    record FastRedeemOutcome(String confirmNo, BigDecimal nav, BigDecimal shares, Long amountFen) {
    }
}
