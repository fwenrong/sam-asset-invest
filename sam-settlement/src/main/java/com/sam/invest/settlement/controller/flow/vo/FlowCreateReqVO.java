package com.sam.invest.settlement.controller.flow.vo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;

@Data
public class FlowCreateReqVO {

    /** 银行流水号 */
    @NotBlank(message = "银行流水号不能为空")
    @Size(max = 60, message = "银行流水号最长 60 字符")
    private String txnNo;

    /** 方向：0-入金（缴款进募集户） 1-出金（专户划出返款） */
    @NotNull(message = "方向不能为空")
    private Integer direction;

    /** 金额（分） */
    @NotNull(message = "金额不能为空")
    @Positive(message = "金额必须大于 0")
    private Long amount;

    /** 本方账户账号（产品侧：募集户/专户，出金流水自动匹配键） */
    private String accountNo;

    /** 对方账户账号（客户侧） */
    private String counterAccountNo;

    /** 对方户名 */
    private String counterAccountName;

    /** 关联产品 ID（可空） */
    private Long productId;

    @Size(max = 200, message = "摘要最长 200 字符")
    private String summary;

    /** 交易时间（空则取当前时间） */
    private LocalDateTime txnTime;
}
