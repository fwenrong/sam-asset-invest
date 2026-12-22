package com.sam.invest.exchange.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("exchange_corporate_action")
public class ExchangeCorporateActionDO extends BaseDO {

    private String actionNo;
    private String exchange;
    private String securityCode;
    private String securityName;
    private String actionType;
    private LocalDate recordDate;
    private LocalDate exDate;
    @TableField("cash_div_per_10")
    private BigDecimal cashDivPer10;
    @TableField("bonus_ratio_per_10")
    private BigDecimal bonusRatioPer10;
    @TableField("rights_ratio_per_10")
    private BigDecimal rightsRatioPer10;
    private BigDecimal rightsPrice;
    private String holdingDaysBucket;
    private String status;
    private Long totalCashFen;
    private Long totalTaxFen;
    private Long totalSharesAdded;
    private Integer affectedPositions;
    private String remark;
}
