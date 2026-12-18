package com.sam.invest.system.controller.role.vo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class RoleSaveReqVO {

    /** 更新时必填，创建时为空 */
    private Long id;

    @NotBlank(message = "角色名称不能为空")
    @Size(max = 30, message = "角色名称最长 30 个字符")
    private String name;

    /** 角色标识（接口鉴权用），小写字母/数字/下划线 */
    @NotBlank(message = "角色编码不能为空")
    @Pattern(regexp = "^[a-z][a-z0-9_]{1,49}$", message = "角色编码须为小写字母开头，仅含小写字母/数字/下划线，2-50 位")
    private String code;

    private Integer sort;

    /** 状态：0-启用 1-停用（更新用） */
    private Integer status;

    /** 数据权限范围：ALL / ORG / SELF */
    private String dataScope;

    /** 允许访问的产品类型逗号分隔（如 "1,2"，空表示不限） */
    @Size(max = 64, message = "产品线范围配置过长")
    private String scopeProductTypes;

    /** 允许访问的独立财务账套编码逗号分隔（如 "BOOK-HQ,BOOK-SH"） */
    @Size(max = 255, message = "账套范围配置过长")
    private String scopeBookCodes;

    @Size(max = 200, message = "备注最长 200 字符")
    private String remark;
}
