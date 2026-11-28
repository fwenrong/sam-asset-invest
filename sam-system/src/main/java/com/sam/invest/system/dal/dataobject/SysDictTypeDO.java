package com.sam.invest.system.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 字典类型（如 客户类型 customer_type）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sys_dict_type")
public class SysDictTypeDO extends BaseDO {

    /** 字典名称 */
    private String name;

    /** 字典编码（业务侧按编码取值，如 customer_type / cert_type） */
    private String code;

    /** 备注 */
    private String remark;

    /** 状态：0-启用 1-停用（停用后业务侧按编码查询返回空） */
    private Integer status;
}
