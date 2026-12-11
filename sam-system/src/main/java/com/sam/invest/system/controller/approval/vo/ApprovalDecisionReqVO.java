package com.sam.invest.system.controller.approval.vo;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class ApprovalDecisionReqVO {

    @NotNull(message = "复核工单 ID 不能为空")
    private Long id;

    @Size(max = 500, message = "复核意见最长 500 字符")
    private String comment;
}
