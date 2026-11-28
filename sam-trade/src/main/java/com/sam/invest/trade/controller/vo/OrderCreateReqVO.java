package com.sam.invest.trade.controller.vo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class OrderCreateReqVO {

    /** 业务类型：0-申购 1-赎回 */
    @NotNull(message = "业务类型不能为空")
    @Min(0) @Max(1)
    private Integer bizType;

    @NotNull(message = "客户不能为空")
    private Long customerId;

    @NotNull(message = "产品不能为空")
    private Long productId;

    /** 申购金额 / 赎回金额（单位：分，前端由元 ×100 转换），MVP 按金额申赎 */
    @NotNull(message = "交易金额不能为空")
    @Positive(message = "交易金额必须大于 0")
    private Long amount;

    @Size(max = 200, message = "备注最长 200 字符")
    private String remark;

    /** 客户端幂等键：同一键重复提交返回既有订单（防网络重试/双击下单） */
    @Size(max = 64, message = "幂等键最长 64 字符")
    private String clientReqId;
}
