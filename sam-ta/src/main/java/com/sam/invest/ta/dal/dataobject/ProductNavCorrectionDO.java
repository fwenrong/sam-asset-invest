package com.sam.invest.ta.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 正式净值更正与关联订单差额重算台账（对应表 product_nav_correction）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("product_nav_correction")
public class ProductNavCorrectionDO extends BaseDO {

    private String correctionNo;
    private Long productId;
    private String productCode;
    private String productName;
    private LocalDate navDate;
    private Long productNavId;
    private BigDecimal oldNav;
    private BigDecimal newNav;
    private BigDecimal oldAccNav;
    private BigDecimal newAccNav;
    private Integer oldVersion;
    private Integer newVersion;
    private String reason;
    private Long approvalRequestId;
    private Integer affectedOrderCount;
    private BigDecimal totalShareDelta;
    private Long totalPayoutDeltaFen;
    private String detailJson;
    private String makerUsername;
    private String checkerUsername;
}
