package com.sam.invest.customer.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 客户（个人 / 机构）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("customer")
public class CustomerDO extends BaseDO {

    /** 客户编号（C + 日期 + 流水） */
    private String customerNo;

    /** 客户名称 */
    private String name;

    /** 类型：0-个人 1-机构 */
    private Integer type;

    /** 证件类型：0-身份证 1-统一社会信用代码 2-护照 */
    private Integer certType;

    /** 证件号码 */
    private String certNo;

    private String mobile;

    private String email;

    /** 风险等级：R1-R5 */
    private String riskLevel;

    /** 风险测评有效期 */
    private LocalDate riskExpireDate;

    /** 最近风险测评时间 */
    private LocalDateTime riskAssessTime;

    /** 投资者类别：0-普通投资者 1-专业投资者 */
    private Integer professionalInvestor;

    /** 状态：0-正常 1-冻结 */
    private Integer status;

    /** 中登基金账号（TAAccountID） */
    private String taAccountNo;

    /** TA账户状态：UNOPENED/OPEN_SENT/OPENED/CLOSE_SENT/CLOSED */
    private String taAccountStatus;

    /** 所属机构编码 */
    private String orgCode;

    /** 归属客户经理/经办人 ID */
    private Long ownerUserId;

    private String remark;
}
