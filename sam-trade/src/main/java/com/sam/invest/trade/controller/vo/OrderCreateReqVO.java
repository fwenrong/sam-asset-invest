package com.sam.invest.trade.controller.vo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class OrderCreateReqVO {

    /** 业务类型：0-申购 1-赎回 */
    @NotNull(message = "业务类型不能为空")
    @Min(0) @Max(1)
    private Integer bizType;

    /** 赎回模式：0-按金额 1-按份额 2-全额清仓 3-T+0快速赎回（仅 bizType=1 且货币型生效） */
    @Min(0) @Max(3)
    private Integer redeemMode;

    /** 订单类别：0-常规申赎 1-募集期认购（可空，募集中产品自动识别为 1） */
    @Min(0) @Max(1)
    private Integer orderKind;

    @NotNull(message = "客户不能为空")
    private Long customerId;

    @NotNull(message = "产品不能为空")
    private Long productId;

    /** 申购金额 / 按金额赎回金额（分；按份额/全额清仓赎回时可空） */
    @Positive(message = "交易金额必须大于 0")
    private Long amount;

    /** 赎回份额（当 bizType=1 且 redeemMode=1 时必填） */
    @Positive(message = "赎回份额必须大于 0")
    private BigDecimal redeemShares;

    @Size(max = 200, message = "备注最长 200 字符")
    private String remark;

    /** 客户端幂等键：同一键重复提交返回既有订单（防网络重试/双击下单） */
    @Size(max = 64, message = "幂等键最长 64 字符")
    private String clientReqId;

    /** 指定联动客户资金账户（可空，默认取客户主正常账户） */
    private Long fundAccountId;

    /** 若产品允许越级确认（forbidMismatch=0），前端风险提示弹窗二次确认后传 true */
    private Boolean confirmRiskMismatch;

    /** 巨额赎回客户意愿：0-顺延下一交易日 1-取消未确认部分 */
    @Min(0) @Max(1)
    private Integer largeRedeemAction;

    /** 委托提交时刻（可空默认当前系统时间，用于 15:00 收市截点判定与柜台回放） */
    private java.time.LocalDateTime orderTime;
}
