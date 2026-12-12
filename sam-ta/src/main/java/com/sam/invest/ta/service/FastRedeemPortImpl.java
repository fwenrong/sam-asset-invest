package com.sam.invest.ta.service;

import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.ta.service.manager.TaManager;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.service.port.TradeFastRedeemPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 货币基金 T+0 快速赎回实时确认与垫资端口实现（参数在服务层构造，原子提交下沉至 TaManager）。
 */
@Service
@RequiredArgsConstructor
public class FastRedeemPortImpl implements TradeFastRedeemPort {

    private final SerialService serialService;
    private final TaManager taManager;

    @Override
    public FastRedeemOutcome executeFastRedeem(TradeOrderDO order, ProductDO product, Long fundAccountId,
                                                BigDecimal shares, LocalDate applyDate, String operator) {
        if (shares == null || shares.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ServiceException(400, "快赎份额必须大于 0");
        }
        BigDecimal nav = product.getNav() != null && product.getNav().compareTo(BigDecimal.ZERO) > 0
                ? product.getNav() : BigDecimal.ONE;
        long amountFen = MoneyUtil.toFen(shares.multiply(nav));
        String key = serialService.dateKey("TA");
        String confirmNo = key + serialService.nextFormatted(key, 8);
        return taManager.executeFastRedeemAtomically(
                order, product, fundAccountId, shares, nav, amountFen, applyDate, confirmNo);
    }
}
