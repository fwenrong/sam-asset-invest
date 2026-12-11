package com.sam.invest.customer.controller.vo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDate;

@Data
public class CustomerSaveReqVO {

    /** 更新时必填 */
    private Long id;

    @NotBlank(message = "客户名称不能为空")
    @Size(max = 100, message = "客户名称最长 100 字符")
    private String name;

    @NotNull(message = "客户类型不能为空")
    private Integer type;

    @NotNull(message = "证件类型不能为空")
    private Integer certType;

    @NotBlank(message = "证件号码不能为空")
    @Size(max = 50, message = "证件号码最长 50 字符")
    private String certNo;

    private String mobile;

    private String email;

    /** 风险等级 R1-R5，默认 R2 */
    @Pattern(regexp = "R[1-5]", message = "风险等级须为 R1-R5")
    private String riskLevel;

    /** 风险测评有效期（不填创建时默认一年） */
    private LocalDate riskExpireDate;

    /** 投资者类别：0-普通投资者 1-专业投资者 */
    private Integer professionalInvestor;

    /** 所属机构编码（不填默认当前经办人机构） */
    private String orgCode;

    /** 归属经办人 ID */
    private Long ownerUserId;

    private String remark;

    /** 银行账户（可空，创建时一并登记） */
    private BankAccount bankAccount;

    @Data
    public static class BankAccount {

        private String bankName;
        /** 开户行联行号 */
        private String bankNo;
        private String bankAccountNo;
        private String bankAccountName;
    }
}
