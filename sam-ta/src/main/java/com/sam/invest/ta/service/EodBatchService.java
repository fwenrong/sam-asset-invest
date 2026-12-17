package com.sam.invest.ta.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.ta.dal.dataobject.EodBatchLogDO;

import java.time.LocalDate;
import java.util.Map;

/**
 * 日终批处理中心：日终行情入库、超时未缴款自动撤单、T+1 自动 TA 批量确认、日费用计提、日终自动对账。
 */
public interface EodBatchService {

    String STEP_NAV_SYNC = "NAV_SYNC";
    String STEP_AUTO_CANCEL_UNPAID = "AUTO_CANCEL_UNPAID";
    String STEP_RAISE_SETTLE = "RAISE_SETTLE";
    String STEP_AUTO_CONFIRM = "AUTO_CONFIRM";
    String STEP_MONEY_FUND_YIELD = "MONEY_FUND_YIELD";
    String STEP_HOLDING_SNAPSHOT = "HOLDING_SNAPSHOT";
    String STEP_FEE_ACCRUAL = "FEE_ACCRUAL";
    String STEP_AUTO_RECONCILE = "AUTO_RECONCILE";
    String STEP_OFD_SFTP_PUSH = "OFD_SFTP_PUSH";
    String STEP_OFD_SFTP_PULL = "OFD_SFTP_PULL";
    String STEP_FULL_EOD = "FULL_EOD";

    /** 执行单个日终批处理步骤并落库执行日志 */
    EodBatchLogDO runStep(String stepCode, LocalDate bizDate, Integer unpaidTimeoutHours,
                          String triggerType, String operator);

    /** 一键串联执行完整日终批处理全链路 */
    Map<String, Object> runFullEod(LocalDate bizDate, Integer unpaidTimeoutHours,
                                   String triggerType, String operator);

    /** 分页查询日终批处理执行日志 */
    PageResult<EodBatchLogDO> getLogPage(LocalDate bizDate, String stepCode, int pageNo, int pageSize);
}
