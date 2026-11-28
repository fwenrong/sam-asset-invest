package com.sam.invest.system.controller.dict.vo;

import com.sam.invest.common.pojo.PageParam;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class DictTypePageReqVO extends PageParam {

    /** 字典名称/编码模糊查询 */
    private String keyword;

    /** 状态：0-启用 1-停用 */
    private Integer status;
}
