package com.sam.invest.product.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 基金产品。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("product")
public class ProductDO extends BaseDO {

    /** 产品代码（6 位，演示数据使用 9xxxxx 虚构段） */
    private String productCode;

    /** 产品全称 */
    private String name;

    private String shortName;

    /** 类型：0-股票型 1-债券型 2-混合型 3-货币型 4-指数型 5-QDII */
    private Integer type;

    /** 份额类别：A/B/C */
    private String shareClass;

    /** 风险等级 R1-R5 */
    private String riskLevel;

    /** 适当性越级策略：1-严格拦截 0-需确认放行 */
    private Integer forbidMismatch;

    /** 越级申购冷静期小时数（0=不启用，推荐24） */
    private Integer coolingPeriodHours;

    /** 最新单位净值 */
    private BigDecimal nav;

    /** 累计净值 */
    private BigDecimal navAcc;

    /** 净值日期 */
    private LocalDate navDate;

    /** 产品规模（分） */
    private Long scale;

    private String manager;

    private String custodian;

    /** 申购费率（0.0150 = 1.5%） */
    private BigDecimal feePurchase;

    /** 赎回费率 */
    private BigDecimal feeRedeem;

    /** 管理费率 */
    private BigDecimal feeManagement;

    /** 托管费率（年化，默认 0.20%） */
    private BigDecimal feeCustodian;

    /** 年化销售服务费率（C 类份额适用） */
    private BigDecimal feeSalesService;

    /** 最低首次申购金额（分） */
    private Long minPurchaseAmount;

    /** 最低追加申购金额（分） */
    private Long minAddPurchaseAmount;

    /** 单笔申购上限（分，NULL 不限） */
    private Long maxSinglePurchaseAmount;

    /** 单客户单日累计申购上限（分，NULL 不限） */
    private Long dailyPurchaseLimit;

    /** 单客户最大持有上限（分，NULL 不限） */
    private Long maxHoldingAmount;

    /** 最低赎回份额 */
    private BigDecimal minRedeemShares;

    /** 最低保留持仓份额 */
    private BigDecimal minHoldingShares;

    /** 成立日期 */
    private LocalDate estDate;

    /** 募集期起始日（认购受理起点） */
    private LocalDate raiseStartDate;

    /** 募集期结束日（此后申购转为普通申购） */
    private LocalDate raiseEndDate;

    /** 封闭期截止日（该日前禁止申购与赎回） */
    private LocalDate closedEndDate;

    /** 募集期认购资金利息年化利率（成立日折算份额） */
    private BigDecimal raiseInterestRate;

    /** 最低成立募集规模（分，NULL 不限） */
    private Long minEstablishAmount;

    /** 最低有效认购户数（NULL 不限） */
    private Integer minEstablishHolders;

    /** 募集失败原因 */
    private String raiseFailReason;

    /** 清盘基准日 */
    private LocalDate liquidateDate;

    /** 清盘原因 */
    private String liquidateReason;

    /** 巨额赎回检查开关：0-关闭 1-启用 */
    private Integer hugeRedeemEnabled;

    /** 巨额赎回阈值：单日净赎回/上一日总份额（默认 0.1000 = 10%） */
    private BigDecimal hugeRedeemThreshold;

    /** 巨额赎回策略：DEFER-超额整单顺延 PRORATA-按比例确认 CANCEL-超额整单撤销 */
    private String hugeRedeemPolicy;

    /** T+0 快速赎回开关（仅货币型 type=3 生效） */
    private Integer quickRedeemEnabled;

    /** 单客户单日 T+0 快速赎回限额（分，NULL 不限） */
    private Long quickRedeemDailyLimit;

    /** T+0 垫资池总额度（分，NULL 不限） */
    private Long quickRedeemAdvanceMax;

    /** T+0 垫资池当前余额（分，下单即垫付扣减、产品专户出金后回补） */
    private Long quickRedeemAdvanceBalance;

    /** 最新万份收益（元/万份，货币型） */
    @TableField("profit_10k")
    private BigDecimal profit10k;

    /** 最新七日年化收益率（%，货币型） */
    @TableField("annualized_7d")
    private BigDecimal annualized7d;

    /** 状态：0-正常 1-暂停申购 2-清算中 3-募集中 4-封闭期 5-募集失败 6-已清盘 */
    private Integer status;

    private String remark;

    /** 募集账户开户行（缴款入金，资金清算确认缴款到账用） */
    private String raiseBankName;

    /** 募集账户账号 */
    private String raiseBankAccountNo;

    /** 募集账户户名 */
    private String raiseBankAccountName;

    /** 募集账户联行号 */
    private String raiseBankNo;

    /** 产品专户开户行（返款出金） */
    private String productBankName;

    /** 产品专户账号 */
    private String productBankAccountNo;

    /** 产品专户户名 */
    private String productBankAccountName;

    /** 产品专户联行号 */
    private String productBankNo;

    /** 发行/管理机构编码 */
    private String orgCode;

    /** 独立财务核算账套编码 */
    private String bookCode;

    /** 货币型产品类型值 */
    public static final int TYPE_MONEY = 3;
    public static final int STATUS_NORMAL = 0;
    public static final int STATUS_PAUSED = 1;
    public static final int STATUS_LIQUIDATING = 2;
    public static final int STATUS_RAISING = 3;
    public static final int STATUS_CLOSED = 4;
    public static final int STATUS_RAISE_FAILED = 5;
    public static final int STATUS_LIQUIDATED = 6;
    /** 巨额赎回策略：超额整单顺延 */
    public static final String HUGE_POLICY_DEFER = "DEFER";
    /** 巨额赎回策略：按比例确认 */
    public static final String HUGE_POLICY_PRORATA = "PRORATA";
    /** 巨额赎回策略：超额整单撤销 */
    public static final String HUGE_POLICY_CANCEL = "CANCEL";

    /** 指定日期是否处于募集期（raise_start_date ≤ date ≤ raise_end_date） */
    public boolean isRaisingPeriod(LocalDate date) {
        if (raiseEndDate == null || date.isAfter(raiseEndDate)) {
            return false;
        }
        return raiseStartDate == null || !date.isBefore(raiseStartDate);
    }

    /** 指定日期是否处于封闭期（募集中尚未成立不视作封闭期；成立后 closed_end_date 之前禁止申赎） */
    public boolean isInClosedPeriod(LocalDate date) {
        if (Integer.valueOf(3).equals(status)) {
            return false;
        }
        return closedEndDate != null && !date.isAfter(closedEndDate);
    }

    /** 产品在指定日期是否已成立（成立日统一按面值折算认购份额） */
    public boolean isEstablished(LocalDate date) {
        return estDate != null && !estDate.isAfter(date);
    }

    /** 是否处于清算中或不可再交易的终态（清算中 / 募集失败 / 已清盘） */
    public boolean isLiquidatingOrFinal() {
        return Integer.valueOf(STATUS_LIQUIDATING).equals(status)
                || Integer.valueOf(STATUS_RAISE_FAILED).equals(status)
                || Integer.valueOf(STATUS_LIQUIDATED).equals(status);
    }

    /** 巨额赎回阈值（缺省 10%） */
    public BigDecimal effectiveHugeRedeemThreshold() {
        return hugeRedeemThreshold == null ? new BigDecimal("0.1000") : hugeRedeemThreshold;
    }

    /** 巨额赎回策略（缺省顺延 DEFER） */
    public String effectiveHugeRedeemPolicy() {
        return hugeRedeemPolicy == null || hugeRedeemPolicy.isBlank() ? HUGE_POLICY_DEFER : hugeRedeemPolicy;
    }
}
