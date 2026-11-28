package com.sam.invest.ta.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 份额台账分录（复式记账思想：持仓余额 = 分录之和，可重算校验）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("share_ledger_entry")
public class ShareLedgerEntryDO extends BaseDO {

    private Long customerId;
    private Long productId;
    private String productCode;

    /** 业务类型：0-申购 1-赎回 2-分红再投 3-初始登记 */
    private Integer bizType;

    /** 关联确认编号 */
    private String confirmNo;

    /** 业务发生日 */
    private LocalDate bizDate;

    /** 份额变动（正-增加 负-减少） */
    private BigDecimal changeShares;

    /** 适用净值 */
    private BigDecimal nav;

    /** 发生金额 */
    private BigDecimal amount;

    /** 变动后份额（便于台账逐笔展示期初→变动→期末） */
    private BigDecimal afterShares;
}
