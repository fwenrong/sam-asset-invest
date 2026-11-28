package com.sam.invest.settlement.controller.flow.vo;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class FlowMatchReqVO {

    @NotNull(message = "流水 ID 不能为空")
    private Long txnId;

    @NotNull(message = "单据 ID 不能为空")
    private Long billId;
}
