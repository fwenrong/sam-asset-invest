package com.sam.invest.ta.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 产品管理费与托管费日计提台账。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("product_fee_accrual")
public class ProductFeeAccrualDO extends BaseDO {

    private Long productId;
    private String productCode;
    private String productName;
    private LocalDate accrualDate;
    private BigDecimal totalShares;
    private BigDecimal nav;
    private Long aumFen;
    private BigDecimal managementFeeRate;
    private BigDecimal custodianFeeRate;
    private BigDecimal salesServiceFeeRate;
    private Long managementFeeFen;
    private Long custodianFeeFen;
    private Long salesServiceFeeFen;
    private Long totalFeeFen;
    private String status;
    private String settlementBillNo;
    private java.time.LocalDateTime settledTime;
    private String bookCode;
    private String remark;
}
