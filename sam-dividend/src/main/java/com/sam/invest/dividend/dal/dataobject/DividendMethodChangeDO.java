package com.sam.invest.dividend.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 客户分红方式变更单（现金分红 ↔ 红利再投）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("dividend_method_change")
public class DividendMethodChangeDO extends BaseDO {

    private String changeNo;

    private Long customerId;
    private String customerName;

    private Long productId;
    private String productCode;
    private String productName;

    /** 原分红方式：0-现金 1-红利再投 */
    private Integer fromMethod;
    /** 目标分红方式：0-现金 1-红利再投 */
    private Integer toMethod;

    private LocalDate effectiveDate;

    /** PENDING-待生效 APPLIED-已生效 CANCELLED-已撤销 */
    private String status;

    private LocalDateTime appliedTime;
    private String remark;
    private String clientReqId;
}
