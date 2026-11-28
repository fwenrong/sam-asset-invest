package com.sam.invest.product.dal.dataobject;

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

    /** 单位净值 */
    private BigDecimal nav;

    /** 累计净值 */
    private BigDecimal navAcc;
}
