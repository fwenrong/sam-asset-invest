package com.sam.invest.exchange.enums;

import com.sam.invest.common.exception.ErrorCode;
import lombok.Getter;

/**
 * exchange 模块错误码：1-010-000-000 起。
 */
@Getter
public enum ErrorCodeConstants implements ErrorCode {

    SECURITY_NOT_EXISTS(1_010_000_000, "场内证券不存在"),
    SECURITY_CODE_DUPLICATE(1_010_000_001, "同交易所下该证券代码已存在"),
    SECURITY_SUSPENDED_OR_DELISTED(1_010_000_002, "证券当前处于停牌或退市状态，不可交易"),
    SHAREHOLDER_NOT_EXISTS(1_010_000_003, "股东账户不存在"),
    SHAREHOLDER_NO_DUPLICATE(1_010_000_004, "同交易所下该股东代码已存在"),
    SESSION_NOT_EXISTS(1_010_000_005, "交易所时段配置不存在"),
    SESSION_CODE_DUPLICATE(1_010_000_006, "同交易所下该时段编码已存在"),
    ORDER_RULE_VIOLATION(1_010_000_007, "委托申报不符合市场交易规则"),
    QUOTE_NOT_EXISTS(1_010_000_008, "暂未获取到该证券实时行情快照"),
    SHAREHOLDER_INVALID_FOR_EXCHANGE(1_010_000_009, "股东账户未生效、已冻结或交易所不匹配"),
    MARKET_SESSION_CLOSED(1_010_000_010, "当前非可报单/可撤单时段"),
    POSITION_INSUFFICIENT(1_010_000_011, "可用证券持仓不足（含 T+1 当日买入不可卖限制）"),
    FUND_INSUFFICIENT(1_010_000_012, "可用资金余额不足，盘前验资未通过"),
    PRICE_CAGE_VIOLATION(1_010_000_013, "申报价格超出盘中价格笼子限制范围"),
    WASH_TRADE_BLOCKED(1_010_000_014, "触发自成交风控拦截：同客户存在可成交反向挂单"),
    BLACKLIST_BLOCKED(1_010_000_015, "触发合规黑名单拦截，禁止场内委托"),
    ORDER_NOT_EXISTS(1_010_000_016, "场内委托单不存在"),
    ORDER_STATUS_CONFLICT(1_010_000_017, "委托单状态已变更，不可撤单"),
    BROKER_GATEWAY_UNAVAILABLE(1_010_000_018, "券商报盘通道当前未连接或不可用"),
    EXECUTION_REPORT_INVALID(1_010_000_019, "成交回报参数非法或委托未匹配"),
    EXECUTION_QTY_EXCEEDED(1_010_000_020, "累计成交数量超过委托申报数量"),
    POSITION_NOT_EXISTS(1_010_000_021, "场内证券持仓记录不存在"),
    COST_METHOD_INVALID(1_010_000_022, "不支持的成本核算方法（仅支持 WEIGHTED_AVG / FIFO）"),
    CORPORATE_ACTION_NOT_EXISTS(1_010_000_023, "公司行动公告不存在"),
    CORPORATE_ACTION_ALREADY_EXECUTED(1_010_000_024, "该公司行动已执行除权除息，不可重复执行"),
    ETF_PCF_NOT_EXISTS(1_010_000_025, "未找到对应的 ETF 每日 PCF 清单"),
    CBOND_OPERATION_INVALID(1_010_000_026, "可转债特色业务参数或持仓校验未通过");

    private final int code;
    private final String msg;

    ErrorCodeConstants(int code, String msg) {
        this.code = code;
        this.msg = msg;
    }
}
