package com.sam.invest.dashboard.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 资金账户细粒度异常监控台账。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("fund_account_anomaly")
public class FundAccountAnomalyDO extends BaseDO {

    /** 异常编号（FA+yyMMdd+8位流水） */
    private String anomalyNo;

    /** 幂等去重键（book:accountId:type:bizDate） */
    private String dedupKey;

    /** 独立财务账套编码 */
    private String bookCode;

    /** 所属机构编码 */
    private String orgCode;

    private Long customerId;

    private String customerName;

    private Long fundAccountId;

    private String accountNo;

    /** FAST_IN_OUT / STRUCTURED_SPLIT / DORMANT_REACTIVATED / FREQ_VERIFY_FAIL / OVERFREEZE_OR_SPIKE */
    private String anomalyType;

    /** WARN / CRITICAL */
    private String severity;

    /** 触发涉及金额（分） */
    private Long triggerAmountFen;

    private Integer txnCount;

    private Integer windowHours;

    private String summary;

    private String evidenceJson;

    /** OPEN / INVESTIGATING / CONFIRMED_SUSPICIOUS / DISMISSED */
    private String status;

    private String relatedAlertNo;

    private String relatedAmlReportNo;

    private String handledBy;

    private LocalDateTime handledTime;

    private String handleRemark;
}
