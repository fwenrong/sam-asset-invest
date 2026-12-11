package com.sam.invest.system.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 高风险操作双人复核策略配置（对应表 approval_policy）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("approval_policy")
public class ApprovalPolicyDO extends BaseDO {

    /** 动作类型编码 */
    private String actionType;

    /** 动作名称 */
    private String actionName;

    /** 是否启用双人复核：1-是 0-否 */
    private Integer dualControl;

    /** 是否严禁无复核直连：1-严禁直连 0-按门槛或环境开关控制 */
    private Integer strictDirectBlock;

    /** 金额阈值（分，0 表示不限金额均需复核） */
    private Long amountThreshold;

    /** 备注 */
    private String remark;
}
