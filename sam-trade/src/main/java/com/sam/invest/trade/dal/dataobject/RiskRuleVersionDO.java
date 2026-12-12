package com.sam.invest.trade.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("risk_rule_version")
public class RiskRuleVersionDO extends BaseDO {

    private String ruleCode;
    private String ruleName;
    private Integer versionNo;
    private String status;
    private Long singleOrderLimitFen;
    private Long dailyCustLimitFen;
    private Integer defaultCoolingHours;
    private Integer forbidCrossRisk;
    private String blacklistBlockMode;
    private Long largeRedeemAlertFen;
    private LocalDateTime effectiveFrom;
    private String publishedBy;
    private LocalDateTime publishedTime;
    private String remark;
    private String orgCode;
}
