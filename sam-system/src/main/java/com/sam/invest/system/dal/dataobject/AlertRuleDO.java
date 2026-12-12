package com.sam.invest.system.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("alert_rule")
public class AlertRuleDO extends BaseDO {

    private String ruleCode;
    private String ruleName;
    private String category;
    private String severity;
    private Long thresholdVal;
    private Integer cooldownMinutes;
    private String webhookUrl;
    private Integer notifyStation;
    private Integer enabled;
    private String remark;
}
