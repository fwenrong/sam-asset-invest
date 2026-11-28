package com.sam.invest.system.controller.dict.vo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class DictTypeSaveReqVO {

    /** 更新时必填，创建时为空 */
    private Long id;

    @NotBlank(message = "字典名称不能为空")
    @Size(max = 50, message = "字典名称最长 50 个字符")
    private String name;

    /** 字典编码（业务侧按编码取值），小写字母/数字/下划线 */
    @NotBlank(message = "字典编码不能为空")
    @Pattern(regexp = "^[a-z][a-z0-9_]{1,49}$", message = "字典编码须为小写字母开头，仅含小写字母/数字/下划线，2-50 位")
    private String code;

    @Size(max = 200, message = "备注最长 200 字符")
    private String remark;

    /** 状态：0-启用 1-停用 */
    private Integer status;
}
