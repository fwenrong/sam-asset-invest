package com.sam.invest.system.controller.approval.vo;

import com.sam.invest.common.pojo.PageParam;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class ApprovalPageReqVO extends PageParam {

    private String actionType;

    private String status;

    private String keyword;

    private String orgCode;
}
