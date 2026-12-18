package com.sam.invest.dashboard.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 反洗钱大额与可疑交易监管报送台账。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("aml_report_record")
public class AmlReportRecordDO extends BaseDO {

    /** AML报送编号（AML+yyMMdd+8位流水） */
    private String reportNo;

    /** LARGE_VALUE / SUSPICIOUS */
    private String reportType;

    /** 监管特征编码：0502/0503/ST_FAST_INOUT/ST_SPLIT/ST_AML_HIT/... */
    private String featureCode;

    private String bookCode;

    private String orgCode;

    private String pbocOrgCode;

    private String legalEntityName;

    private LocalDate reportDate;

    private Long customerId;

    private String customerName;

    /** 0-自然人 1-非自然人/机构 */
    private Integer customerType;

    private Integer certType;

    private String certNo;

    private String accountNo;

    private Long totalAmountFen;

    private Integer txnCount;

    private Integer riskScore;

    private String reason;

    private String detailJson;

    private String xmlContent;

    private String xmlSha256;

    /** DRAFT / EXPORTED / SUBMITTED */
    private String status;

    private String exportNo;

    private String pbocReceiptNo;

    private String submittedBy;

    private LocalDateTime submittedTime;
}
