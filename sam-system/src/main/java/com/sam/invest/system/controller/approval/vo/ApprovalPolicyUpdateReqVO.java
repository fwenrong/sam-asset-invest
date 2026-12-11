package com.sam.invest.system.controller.approval.vo;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class ApprovalPolicyUpdateReqVO {

    @NotNull(message = "策略 ID 不能为空")
    private Long id;

    @NotNull(message = "双人复核开关不能为空")
    private Integer dualControl;

    @NotNull(message = "强制禁直连开关不能为空")
    private Integer strictDirectBlock;

    @NotNull(message = "金额阈值不能为空")
    @Min(value = 0, message = "金额阈值不能小于 0")
    private Long amountThreshold;

    @Size(max = 500, message = "备注最长 500 字符")
    private String remark;
}
