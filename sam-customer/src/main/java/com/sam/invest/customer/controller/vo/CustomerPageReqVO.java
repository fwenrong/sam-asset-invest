package com.sam.invest.customer.controller.vo;

import com.sam.invest.common.pojo.PageParam;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class CustomerPageReqVO extends PageParam {

    /** 客户名称 / 编号 / 证件号 模糊查询 */
    private String keyword;

    /** 类型：0-个人 1-机构 */
    private Integer type;

    /** 风险等级：R1-R5 */
    private String riskLevel;

    /** 状态：0-正常 1-冻结 */
    private Integer status;
}
