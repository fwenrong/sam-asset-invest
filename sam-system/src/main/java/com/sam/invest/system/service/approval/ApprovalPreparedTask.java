package com.sam.invest.system.service.approval;

import lombok.Builder;
import lombok.Data;

/**
 * 复核提交预处理结果（补全机构、产品线、金额、摘要与变更前快照）。
 */
@Data
@Builder
public class ApprovalPreparedTask {

    private String bizKey;
    private String bizTitle;
    private String orgCode;
    private Integer productType;
    private Long amountFen;
    private String normalizedPayloadJson;
    private String beforeValueJson;
}
