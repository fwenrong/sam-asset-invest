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

    /** 是否启用红利所得税代扣：0-否(默认) 1-是 */
    private Integer taxWithholdEnabled;

    /** 个人红利所得税率（默认 0.2000 = 20%） */
    private BigDecimal personalTaxRate;

    /** 机构红利所得税率（默认 0.0000 = 0%） */
    private BigDecimal institutionTaxRate;

    /** 税前分红总额（分） */
    private Long totalGrossAmount;

    /** 代扣红利所得税总额（分） */
    private Long totalTaxAmount;

    /** 分红总额（税后实发，生成明细后回填，分） */
    private Long totalAmount;

    /** 除息前一日净值 */
    private BigDecimal preExNav;

    /** 除息日实际净值 */
    private BigDecimal exNav;

    /** 除息净值校核状态：PENDING/PASSED/WARN */
    private String xdCheckStatus;

    /** 除息净值校核说明 */
    private String xdCheckRemark;

    /** 分红方式：0-现金分红 1-红利再投 */
    private Integer method;

    /** 状态：DRAFT/ANNOUNCED/GENERATED/PAID */
    private String status;

    private String remark;
}
