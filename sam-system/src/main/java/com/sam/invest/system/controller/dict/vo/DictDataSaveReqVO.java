package com.sam.invest.system.controller.dict.vo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class DictDataSaveReqVO {

    /** 更新时必填，创建时为空 */
    private Long id;

    /** 所属字典类型 ID（创建时必填） */
    @NotNull(message = "字典类型不能为空")
    private Long dictTypeId;

    @NotBlank(message = "显示名称不能为空")
    @Size(max = 100, message = "显示名称最长 100 个字符")
    private String label;

    /** 存储值（字符串，如 0 / 1 / R2 / SUBMIT） */
    @NotBlank(message = "存储值不能为空")
    @Size(max = 100, message = "存储值最长 100 个字符")
    private String value;

    private Integer sort;

    @Size(max = 200, message = "备注最长 200 字符")
    private String remark;

    /** 状态：0-启用 1-停用 */
    private Integer status;
}
