package com.sam.invest.trade.dal.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 交易风控决策不可篡改证据留存（只追加）。
 */
@Data
@TableName("trade_risk_evidence")
public class TradeRiskEvidenceDO implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String evidenceNo;
    private Long orderId;
    private String orderNo;
    private Integer bizType;
    private Long customerId;
    private String customerName;
    private Long productId;
    private String productCode;
    private Long ruleVersionId;
    private Integer ruleVersionNo;
    private String decision;
    private Integer blacklistHit;
    private String hitReason;
    private String evidenceJson;
    private String evidenceSha256;
    private String traceId;
    private String orgCode;
    private LocalDateTime createTime;
    private String creator;
}
