package com.sam.invest.dashboard.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.dashboard.dal.dataobject.FundAccountAnomalyDO;

import java.time.LocalDate;
import java.util.Map;

/**
 * 资金账户细粒度异常监控服务（快进快出、拆分规避、睡眠户激活、认证滥用、异常透支/冻结）。
 */
public interface FundAnomalyService {

    /** 扫描指定账套（空表示当前权限范围全部账套）的资金账户异常行为并触发告警 */
    Map<String, Object> scanFundAccountAnomalies(String bookCode, LocalDate bizDate);

    /** 按账套隔离分页查询资金账户异常台账 */
    PageResult<FundAccountAnomalyDO> getAnomalyPage(String bookCode, String anomalyType,
                                                    String status, String severity,
                                                    int pageNo, int pageSize);

    /** 核查处置异常：INVESTIGATING / CONFIRMED_SUSPICIOUS（可选一键转AML可疑报告）/ DISMISSED */
    FundAccountAnomalyDO handleAnomaly(Long id, String targetStatus, String handleRemark,
                                       boolean escalateToAml, String operator);
}
