package com.sam.invest.product.controller.vo;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
public class ProductSaveReqVO {

    /** 更新时必填 */
    private Long id;

    @NotBlank(message = "产品代码不能为空")
    @Pattern(regexp = "\\d{6}", message = "产品代码须为 6 位数字")
    private String productCode;

    @NotBlank(message = "产品名称不能为空")
    @Size(max = 100, message = "产品名称最长 100 字符")
    private String name;

    private String shortName;

    @NotNull(message = "产品类型不能为空")
    private Integer type;

    private String shareClass;

    @Pattern(regexp = "R[1-5]", message = "风险等级须为 R1-R5")
    private String riskLevel;

    /** 适当性越级策略：1-严格拦截 0-需确认放行 */
    private Integer forbidMismatch;

    /** 越级申购冷静期小时数（0=不启用，推荐24） */
    private Integer coolingPeriodHours;

    /** 产品状态：0-正常 1-暂停申购 2-清算中 3-募集中 4-封闭期 5-募集失败 6-已清盘（新建默认0） */
    private Integer status;

    private LocalDate raiseStartDate;
    private LocalDate raiseEndDate;
    private LocalDate closedEndDate;
    private BigDecimal raiseInterestRate;
    private Long minEstablishAmount;
    private Integer minEstablishHolders;
    private Integer hugeRedeemEnabled;
    private BigDecimal hugeRedeemThreshold;
    private String hugeRedeemPolicy;
    private Integer quickRedeemEnabled;
    private Long quickRedeemDailyLimit;
    private Long quickRedeemAdvanceMax;
    private Long quickRedeemAdvanceBalance;
    private BigDecimal profit10k;
    private BigDecimal annualized7d;

    private Long minPurchaseAmount;
    private Long minAddPurchaseAmount;
    private Long maxSinglePurchaseAmount;
    private Long dailyPurchaseLimit;
    private Long maxHoldingAmount;
    private BigDecimal minRedeemShares;
    private BigDecimal minHoldingShares;

    private String manager;
    private String custodian;

    @DecimalMin(value = "0", message = "申购费率不能为负")
    @DecimalMax(value = "0.2", message = "申购费率上限 20%")
    private BigDecimal feePurchase;

    @DecimalMin(value = "0", message = "赎回费率不能为负")
    @DecimalMax(value = "0.2", message = "赎回费率上限 20%")
    private BigDecimal feeRedeem;

    @DecimalMin(value = "0", message = "管理费率不能为负")
    @DecimalMax(value = "0.1", message = "管理费率上限 10%")
    private BigDecimal feeManagement;

    @DecimalMin(value = "0", message = "托管费率不能为负")
    @DecimalMax(value = "0.1", message = "托管费率上限 10%")
    private BigDecimal feeCustodian;

    @DecimalMin(value = "0", message = "销售服务费率不能为负")
    @DecimalMax(value = "0.1", message = "销售服务费率上限 10%")
    private BigDecimal feeSalesService;

    private LocalDate estDate;
    private String remark;

    /** 募集账户开户行（缴款入金） */
    @Size(max = 50, message = "募集账户开户行最长 50 字符")
    private String raiseBankName;

    /** 募集账户账号 */
    @Size(max = 40, message = "募集账户账号最长 40 字符")
    private String raiseBankAccountNo;

    /** 募集账户户名 */
    @Size(max = 100, message = "募集账户户名最长 100 字符")
    private String raiseBankAccountName;

    /** 募集账户联行号 */
    @Size(max = 12, message = "联行号最长 12 位")
    private String raiseBankNo;

    /** 产品专户开户行（返款出金） */
    @Size(max = 50, message = "产品专户开户行最长 50 字符")
    private String productBankName;

    /** 产品专户账号 */
    @Size(max = 40, message = "产品专户账号最长 40 字符")
    private String productBankAccountNo;

    /** 产品专户户名 */
    @Size(max = 100, message = "产品专户户名最长 100 字符")
    private String productBankAccountName;

    /** 产品专户联行号 */
    @Size(max = 12, message = "联行号最长 12 位")
    private String productBankNo;

    /** 发行/管理机构编码（默认当前操作员机构） */
    @Size(max = 32, message = "机构编码最长 32 字符")
    private String orgCode;

    /** 独立财务账套编码（可选，默认按机构映射） */
    @Size(max = 32, message = "账套编码最长 32 字符")
    private String bookCode;
}
