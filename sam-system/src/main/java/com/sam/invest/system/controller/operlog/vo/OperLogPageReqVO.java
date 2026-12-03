package com.sam.invest.system.controller.operlog.vo;

import com.sam.invest.common.pojo.PageParam;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class OperLogPageReqVO extends PageParam {

    private String module;
    private String username;
    private Integer resultCode;
    private String keyword;
}
