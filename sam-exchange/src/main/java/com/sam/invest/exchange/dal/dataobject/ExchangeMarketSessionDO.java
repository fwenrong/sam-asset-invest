package com.sam.invest.exchange.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 交易所盘中交易时段与集合竞价规则。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("exchange_market_session")
public class ExchangeMarketSessionDO extends BaseDO {

    /** 交易所：SSE / SZSE / BSE */
    private String exchange;

    /** 时段编码 */
    private String sessionCode;

    /** 时段名称 */
    private String sessionName;

    /** 开始时间 HH:mm:ss */
    private String startTime;

    /** 结束时间 HH:mm:ss */
    private String endTime;

    /** 允许报单：1-是 0-否 */
    private Integer allowOrder;

    /** 允许撤单：1-是 0-否 */
    private Integer allowCancel;

    /** 时段顺序 */
    private Integer sortOrder;

    /** 是否启用：1-启用 0-停用 */
    private Integer enabled;

    /** 说明 */
    private String remark;
}
