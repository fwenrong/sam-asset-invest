package com.sam.invest.trade.controller.vo;

import com.sam.invest.common.pojo.PageParam;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class OrderPageReqVO extends PageParam {

    /** 业务类型：0-申购 1-赎回；空为全部 */
    private Integer bizType;

    /** 订单状态（OrderStatusEnum 名称）；空为全部 */
    private String status;

    /** 按客户精确过滤（客户详情抽屉用） */
    private Long customerId;

    /** 客户名称/订单号 模糊查询 */
    private String keyword;

    /** 申请日范围 */
    private String beginDate;
    private String endDate;
}
