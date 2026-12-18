package com.sam.invest.system.controller.role.vo;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class RoleRespVO {

    private Long id;
    private String name;
    private String code;
    private Integer sort;
    private Integer status;
    private String dataScope;
    private String scopeProductTypes;
    private String scopeBookCodes;
    private String remark;
    private LocalDateTime createTime;
}
