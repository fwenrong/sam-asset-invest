package com.sam.invest.system.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 高风险操作双人复核工单（对应表 approval_request）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("approval_request")
public class ApprovalRequestDO extends BaseDO {

    /** 复核工单号（SP+yyMMdd+6位流水） */
    private String requestNo;

    /** 动作类型编码 */
    private String actionType;

    /** 业务对象唯一键（防同对象并发提交多个待复核单） */
    private String bizKey;

    /** 业务摘要 */
    private String bizTitle;

    /** 所属机构编码 */
    private String orgCode;

    /** 关联产品类型（用于产品线数据权限校验） */
    private Integer productType;

    /** 涉及金额（分） */
    private Long amountFen;

    /** 经办人提交原因 */
    private String reason;

    /** 执行载荷 JSON */
    private String payloadJson;

    /** 提交前快照 JSON */
    private String beforeValue;

    /** 复核执行后快照 JSON */
    private String afterValue;

    /** 状态：PENDING/APPROVED/REJECTED/CANCELLED/FAILED */
    private String status;

    /** 经办人用户 ID */
    private Long makerUserId;

    /** 经办人账号 */
    private String makerUsername;

    /** 复核人用户 ID（必须 != makerUserId） */
    private Long checkerUserId;

    /** 复核人账号 */
    private String checkerUsername;

    /** 复核意见 */
    private String checkerComment;

    /** 复核时间 */
    private LocalDateTime checkedTime;

    /** 执行结果摘要 */
    private String execResult;
}
