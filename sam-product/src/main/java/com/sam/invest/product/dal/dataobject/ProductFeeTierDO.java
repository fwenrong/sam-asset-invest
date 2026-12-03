package com.sam.invest.product.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/**
 * 产品阶梯费率与赎回惩罚性费率规则。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("product_fee_tier")
public class ProductFeeTierDO extends BaseDO {

    private Long productId;

    /** 业务类型：0-申购金额阶梯（阈值单位：分） 1-赎回持有期阶梯（阈值单位：天） */
    private Integer bizType;

    /** 区间下限（含） */
    private Long thresholdMin;

    /** 区间上限（不含，NULL 表示上不封顶） */
    private Long thresholdMax;

    /** 适用费率（如 0.0150 = 1.50%） */
    private BigDecimal feeRate;

    /** 是否惩罚性费率：0-否 1-是 */
    private Integer isPunitive;

    /** 档位说明 */
    private String remark;
}
