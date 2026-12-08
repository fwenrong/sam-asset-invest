package com.sam.invest.customer.controller.vo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class BankCardVerifyReqVO {

    @NotNull(message = "资金账户 ID 不能为空")
    private Long accountId;

    @Size(max = 32, message = "通道编码过长")
    private String channelCode;

    /** 可选覆盖认证手机号（不传则优先取账户已留存手机号或客户档案手机号） */
    @Size(max = 20, message = "手机号过长")
    private String mobile;

    /** 可选覆盖证件号（不传则取客户档案证件号） */
    @Size(max = 40, message = "证件号过长")
    private String idNo;

    /** 可选覆盖银行卡号/账号 */
    @Size(max = 40, message = "银行账号过长")
    private String bankAccountNo;

    /** 可选覆盖开户名 */
    @Size(max = 100, message = "户名过长")
    private String accountName;
}
