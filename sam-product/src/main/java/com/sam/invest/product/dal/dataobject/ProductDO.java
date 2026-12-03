package com.sam.invest.product.dal.dataobject;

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

    /** 风险等级 R1-R5 */
    private String riskLevel;

    /** 适当性越级策略：1-严格拦截 0-需确认放行 */
    private Integer forbidMismatch;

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

    /** 状态：0-正常 1-暂停申购 2-清算中 */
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
}
