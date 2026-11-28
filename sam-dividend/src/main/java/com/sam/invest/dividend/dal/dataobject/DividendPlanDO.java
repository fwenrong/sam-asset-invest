package com.sam.invest.dividend.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 分红方案。
 *
 * <pre>
 * 状态链：DRAFT(预案) → ANNOUNCED(已公告) → GENERATED(明细已生成) → PAID(已发放)
 * 发放：现金分红 → 每明细生成返款单走清算；红利再投 → 按除息净值折算份额并登记
 * </pre>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("dividend_plan")
public class DividendPlanDO extends BaseDO {

    /** 方案编号：FH + yyMMdd + 3 位流水 */
    private String planNo;

    private Long productId;
    private String productCode;
    private String productName;

    /** 权益登记日 */
    private LocalDate recordDate;

    /** 除息净值日（再投适用净值取该日净值） */
    private LocalDate exNavDate;

    /** 发放日 */
    private LocalDate payDate;

    /** 每份额分红金额（元，单位值与净值同类，保留 4 位小数粒度） */
    private BigDecimal dividendPerUnit;

    /** 分红总额（生成明细后回填，分） */
    private Long totalAmount;

    /** 分红方式：0-现金分红 1-红利再投 */
    private Integer method;

    /** 状态：DRAFT/ANNOUNCED/GENERATED/PAID */
    private String status;

    private String remark;
}
