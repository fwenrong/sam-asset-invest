package com.sam.invest.settlement.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

/**
 * 多账套复式记账财务凭证分录（同一凭证号严格保持借贷必相等，按 book_code 完全隔离）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("fin_voucher_entry")
public class FinVoucherEntryDO extends BaseDO {

    private String voucherNo;
    private String bookCode;
    private String orgCode;
    private LocalDate bizDate;
    private String voucherType;
    private String sourceBizNo;
    private Long productId;
    private Long customerId;
    private String subjectCode;
    private String subjectName;
    /** D-借 / C-贷 */
    private String dcFlag;
    /** 发生额（分） */
    private Long amount;
    private String summary;
    private String postedBy;
}
