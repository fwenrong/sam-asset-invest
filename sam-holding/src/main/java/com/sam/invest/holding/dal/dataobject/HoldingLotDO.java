package com.sam.invest.holding.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 持仓份额批次（FIFO 先进先出持有期与赎回惩罚性费率核算依据）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("holding_lot")
public class HoldingLotDO extends BaseDO {

    private Long customerId;

    private Long productId;

    private String confirmNo;

    /** 起息/确认日期（持有天数起算基准日） */
    private LocalDate bizDate;

    /** 初始登记份额 */
    private BigDecimal initialShares;

    /** 当前剩余未赎回份额 */
    private BigDecimal remainingShares;
}
