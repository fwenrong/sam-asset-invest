package com.sam.invest.ta.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 巨额赎回决策记录。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("huge_redeem_decision")
public class HugeRedeemDecisionDO extends BaseDO {

    private Long productId;
    private String productCode;
    private String productName;
    private LocalDate tradeDate;
    private BigDecimal prevTotalShares;
    private BigDecimal redeemAppliedShares;
    private BigDecimal purchaseAppliedShares;
    private BigDecimal netRedeemShares;
    private BigDecimal ratio;
    private BigDecimal threshold;
    private String policy;
    private BigDecimal quotaShares;
    private BigDecimal confirmRatio;
    private BigDecimal confirmedShares;
    private BigDecimal deferredShares;
    private BigDecimal cancelledShares;
    private String status;
    private String operator;
    private String remark;
}
