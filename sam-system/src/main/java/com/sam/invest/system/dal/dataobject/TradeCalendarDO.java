package com.sam.invest.system.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

/**
 * A 股交易日历。
 *
 * <p>按年度初始化全部自然日为非交易日（is_trading=0），再由 ashareapi 返回的开市日更新为交易日（is_trading=1），
 * 同时支持管理员人工调整与备注说明。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("trade_calendar")
public class TradeCalendarDO extends BaseDO {

    /** 自然日 */
    private LocalDate calDate;

    /** 年份 */
    private Integer calYear;

    /** 星期：1=周一 .. 7=周日 */
    private Integer dayOfWeek;

    /** 是否交易日：0-非交易日 1-交易日 */
    private Integer isTrading;

    /** 是否本周最后交易日：0-否 1-是 */
    private Integer isLastWeek;

    /** 是否本月最后交易日：0-否 1-是 */
    private Integer isLastMonth;

    /** 是否本季最后交易日：0-否 1-是 */
    private Integer isLastQuarter;

    /** 是否本年最后交易日：0-否 1-是 */
    private Integer isLastYear;

    /** 来源：init-初始化 / ashareapi-自动同步 / manual-人工调整 */
    private String source;

    /** 备注 */
    private String remark;
}
