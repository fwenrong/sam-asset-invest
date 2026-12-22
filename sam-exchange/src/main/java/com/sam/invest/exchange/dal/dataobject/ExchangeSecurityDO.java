package com.sam.invest.exchange.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 场内证券主数据与交易规则。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("exchange_security")
public class ExchangeSecurityDO extends BaseDO {

    /** 交易所：SSE / SZSE / BSE */
    private String exchange;

    /** 证券代码（6位） */
    private String securityCode;

    /** 证券简称 */
    private String securityName;

    /** 证券类别：STOCK / ETF / LOF / BOND / CBOND */
    private String securityType;

    /** 板块：MAIN / STAR / CHINEXT / BSE / FUND / BOND */
    private String board;

    /** 交易币种 */
    private String currency;

    /** 交收周期：0-T+0 1-T+1 */
    private Integer settlementCycle;

    /** 涨跌幅限制比例（0=不设限） */
    private BigDecimal priceLimitPct;

    /** 价格笼子偏离比例 */
    private BigDecimal priceCagePct;

    /** 最小变动价位（Tick） */
    private BigDecimal tickSize;

    /** 买入最小申报数量 */
    private Integer buyLotSize;

    /** 卖出最小递增数量 */
    private Integer sellLotSize;

    /** 单笔最大申报数量 */
    private Integer maxSingleQty;

    /** 昨收盘参考价 */
    private BigDecimal prevClose;

    /** 状态：0-正常交易 1-停牌 2-退市终止 */
    private Integer status;

    /** 上市日期 */
    private LocalDate listDate;

    /** 所属机构 */
    private String orgCode;

    /** 所属财务账套 */
    private String bookCode;

    /** 备注 */
    private String remark;
}
