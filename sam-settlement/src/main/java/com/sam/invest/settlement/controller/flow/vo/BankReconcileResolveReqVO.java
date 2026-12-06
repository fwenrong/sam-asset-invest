package com.sam.invest.settlement.controller.flow.vo;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class BankReconcileResolveReqVO {

    @NotNull(message = "对账记录 ID 不能为空")
    private Long id;

    /** 可选：人工指定关联清算单据 ID */
    private Long billId;

    private String remark;
}
