package com.sam.invest.system.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 字典数据项（字典类型下的键值对，value 以字符串存储，由使用方自行转换类型）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sys_dict_data")
public class SysDictDataDO extends BaseDO {

    /** 所属字典类型 ID（sys_dict_type.id，关联用 ID 不用物理外键） */
    private Long dictTypeId;

    /** 显示名称 */
    private String label;

    /** 存储值（字符串，如 0 / 1 / R2 / SUBMIT） */
    private String value;

    /** 排序（升序展示） */
    private Integer sort;

    /** 备注 */
    private String remark;

    /** 状态：0-启用 1-停用（停用项不参与业务侧查询） */
    private Integer status;
}
