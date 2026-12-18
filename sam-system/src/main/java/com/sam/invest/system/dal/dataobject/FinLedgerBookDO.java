package com.sam.invest.system.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 多法人独立财务账套主数据。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("fin_ledger_book")
public class FinLedgerBookDO extends BaseDO {

    /** 独立账套编码（唯一，如 BOOK-HQ / BOOK-SH） */
    private String bookCode;

    /** 账套名称 */
    private String bookName;

    /** 绑定法人/业务机构编码（如 HQ / SH_CORP） */
    private String orgCode;

    /** 法人机构全称 */
    private String legalEntityName;

    /** 统一社会信用代码 */
    private String unifiedCreditCode;

    /** 人行反洗钱报告机构编码 */
    private String pbocOrgCode;

    /** 本位币 */
    private String baseCurrency;

    /** 会计年度 */
    private Integer fiscalYear;

    /** 会计准则 */
    private String accountingStandard;

    /** 自然人大额转账报送标准（分，默认 50000000 = 50 万元） */
    private Long amlLargePersonFen;

    /** 非自然人/机构大额转账报送标准（分，默认 200000000 = 200 万元） */
    private Long amlLargeInstFen;

    /** 拆分交易监控窗口（小时） */
    private Integer amlSplitWindowHours;

    /** 睡眠户静默判定天数 */
    private Integer amlDormantDays;

    /** 状态：0-启用 1-封存 */
    private Integer status;

    private String remark;
}
