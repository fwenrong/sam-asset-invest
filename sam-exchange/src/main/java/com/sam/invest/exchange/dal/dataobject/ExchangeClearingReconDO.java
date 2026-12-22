package com.sam.invest.exchange.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("exchange_clearing_recon")
public class ExchangeClearingReconDO extends BaseDO {

    private LocalDate tradeDate;
    private LocalDate settleDate;
    private String exchange;
    private String brokerChannel;
    private Long buyAmountFen;
    private Long sellAmountFen;
    private Long totalFeeFen;
    private Long netCashFen;
    private Long brokerNetCashFen;
    private Long diffFen;
    private Integer orderCount;
    private Integer execCount;
    private Integer brokerExecCount;
    private String reconStatus;
    private Integer tPlusOneReleased;
    private String detailJson;
    private String remark;
}
