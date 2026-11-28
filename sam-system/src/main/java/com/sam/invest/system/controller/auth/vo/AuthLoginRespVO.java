package com.sam.invest.system.controller.auth.vo;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class AuthLoginRespVO {

    private Long userId;
    /** 令牌名（请求头名称） */
    private String tokenName;
    /** 令牌值 */
    private String tokenValue;
}
