package com.sam.invest.system.controller.approval.vo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class ApprovalSubmitReqVO {

    @NotBlank(message = "动作类型不能为空")
    private String actionType;

    /** 执行载荷 JSON 字符串 */
    @NotBlank(message = "业务载荷不能为空")
    private String payloadJson;

    @NotBlank(message = "请填写提交原因")
    @Size(max = 500, message = "提交原因最长 500 字符")
    private String reason;
}
