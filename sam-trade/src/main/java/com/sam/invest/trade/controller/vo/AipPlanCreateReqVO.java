package com.sam.invest.trade.controller.vo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDate;

@Data
public class AipPlanCreateReqVO {

    @NotNull(message = "客户不能为空")
    private Long customerId;

    @NotNull(message = "产品不能为空")
    private Long productId;

    private Long fundAccountId;

    /** 每期定投金额（分） */
    @NotNull(message = "每期定投金额不能为空")
    @Positive(message = "每期定投金额必须大于 0")
    private Long amount;

    /** 定投周期：DAILY / WEEKLY / MONTHLY */
    @NotBlank(message = "定投周期不能为空")
    private String cycleType;

    /** 周期值：WEEKLY=1..7（周一到周日）；MONTHLY=1..28（每月几号）；DAILY=1 */
    @Min(value = 1, message = "周期值最小为 1")
    @Max(value = 28, message = "周期值最大为 28")
    private Integer cycleValue;

    /** 可选：指定首次扣款基准日（空则按周期自动推算） */
    private LocalDate firstExecDate;

    private Boolean confirmRiskMismatch;

    @Size(max = 200, message = "备注最长 200 字符")
    private String remark;
}
