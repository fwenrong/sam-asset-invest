package com.sam.invest.trade.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("risk_blacklist")
public class RiskBlacklistDO extends BaseDO {

    private String blacklistNo;
    private String targetType;
    private String targetValue;
    private String targetName;
    private String riskLevel;
    private String source;
    private String reason;
    private Integer status;
    private LocalDateTime expireTime;
    private String orgCode;
    private String releasedBy;
    private LocalDateTime releasedTime;
    private String releaseRemark;
}
