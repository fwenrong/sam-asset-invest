package com.sam.invest.product.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 产品净值历史（一个产品一个净值日一条记录）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("product_nav")
public class ProductNavDO extends BaseDO {

    private Long productId;

    private LocalDate navDate;

    private String sourceCode;

    /** 单位净值 */
    private BigDecimal nav;

    /** 累计净值 */
    private BigDecimal navAcc;

    /** 万份收益（元/万份，货币型） */
    @TableField("profit_10k")
    private BigDecimal profit10k;

    /** 七日年化收益率（%，货币型） */
    @TableField("annualized_7d")
    private BigDecimal annualized7d;

    /** 净值版本号（默认 1，正式净值更正每次 +1） */
    private Integer version;

    /** 是否经历过正式净值更正：0-否 1-是 */
    private Integer correctedFlag;

    /** 最近一次更正原因 */
    private String correctionReason;
}
