package com.sam.invest.trade.controller.vo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class SwitchCreateReqVO {

    @NotNull(message = "客户不能为空")
    private Long customerId;

    @NotNull(message = "转出产品不能为空")
    private Long fromProductId;

    @NotNull(message = "转入产品不能为空")
    private Long toProductId;

    /** 0-按份额 1-全额转出 */
    @Min(0) @Max(1)
    private Integer switchMode;

    /** switchMode=0 时必传且 >0 */
    @Positive(message = "转出份额必须大于 0")
    private BigDecimal switchShares;

    private Boolean confirmRiskMismatch;

    @Size(max = 200, message = "备注最长 200 字符")
    private String remark;

    @Size(max = 64, message = "幂等键最长 64 字符")
    private String clientReqId;

    /** 委托提交时刻（可空默认当前系统时间，用于 15:00 收市截点判定） */
    private java.time.LocalDateTime orderTime;
}
