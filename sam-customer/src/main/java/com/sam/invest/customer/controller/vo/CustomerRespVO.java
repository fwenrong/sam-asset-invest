package com.sam.invest.customer.controller.vo;

import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Data
public class CustomerRespVO {

    private Long id;
    private String customerNo;
    private String name;
    private Integer type;
    private Integer certType;
    private String certNo;
    private String mobile;
    private String email;
    private String riskLevel;
    private LocalDate riskExpireDate;
    private LocalDateTime riskAssessTime;
    private Boolean riskExpired;
    private Integer professionalInvestor;
    private Integer status;
    private String taAccountNo;
    private String taAccountStatus;
    private String orgCode;
    private Long ownerUserId;
    private String remark;
    private LocalDateTime createTime;

    /** 资金账户余额合计（详情展示用，分） */
    private Long totalBalance;
    /** 冻结余额合计（分） */
    private Long totalFrozenBalance;
    /** 可用余额合计（分） */
    private Long totalAvailableBalance;

    private List<FundAccount> fundAccounts;

    @Data
    public static class FundAccount {
        private Long id;
        private String accountNo;
        private String bankName;
        /** 开户行联行号 */
        private String bankNo;
        private String bankAccountNo;
        private String bankAccountName;
        /** 总余额（分） */
        private Long balance;
        /** 冻结余额（分） */
        private Long frozenBalance;
        /** 可用余额（分） */
        private Long availableBalance;
        private Integer status;
        private Integer verifyStatus;
        private String verifyMobile;
        private String verifyChannel;
        private LocalDateTime verifyTime;
        private String bookCode;
    }
}
