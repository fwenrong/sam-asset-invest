package com.sam.invest.system.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 角色。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sys_role")
public class SysRoleDO extends BaseDO {

    /** 角色名称 */
    private String name;

    /** 角色标识（用于接口鉴权，如 super_admin / trade_ops / ta_ops / settle_ops） */
    private String code;

    /** 排序 */
    private Integer sort;

    /** 状态：0-启用 1-停用 */
    private Integer status;

    /** 数据权限范围：ALL-全机构 ORG-本机构 SELF-仅本人 */
    private String dataScope;

    /** 允许访问的产品类型逗号分隔（空表示全部） */
    private String scopeProductTypes;

    /** 允许访问的独立财务账套编码逗号分隔（空表示按机构默认账套） */
    private String scopeBookCodes;

    /** 备注 */
    private String remark;
}
