package com.sam.invest.customer.controller.vo;

import lombok.Data;

import java.math.BigDecimal;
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
    private Integer status;
    private String remark;
    private LocalDateTime createTime;

    /** 资金账户余额合计（详情展示用，列表为空，分） */
    private Long totalBalance;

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
        /** 余额（分） */
        private Long balance;
        private Integer status;
    }
}
