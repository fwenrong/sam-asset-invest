package com.sam.invest.dashboard.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.dashboard.dal.dataobject.AmlReportRecordDO;
import com.sam.invest.dashboard.dal.dataobject.FundAccountAnomalyDO;

import java.time.LocalDate;
import java.util.Map;

/**
 * 反洗钱大额交易（LVTR）与可疑交易（STR）筛查、人行 XML 报送服务。
 */
public interface AmlReportService {

    PageResult<AmlReportRecordDO> getReportPage(String bookCode, String reportType, String status,
                                                LocalDate beginDate, LocalDate endDate,
                                                int pageNo, int pageSize);

    AmlReportRecordDO getValidReport(Long id);

    /**
     * 按业务日期和财务账套执行反洗钱大额及可疑交易筛查，并生成带人行 XML 报文的报送草稿。
     */
    Map<String, Object> screenDailyAml(LocalDate reportDate, String bookCode,
                                       Long overridePersonThresholdFen,
                                       Long overrideInstThresholdFen,
                                       String operator);

    /** 由资金账户异常升级生成可疑交易（STR）报送记录 */
    AmlReportRecordDO createFromAnomaly(FundAccountAnomalyDO anomaly, String operator);

    /** 登记人行报送回执编号，完成 SUBMITTED 状态确认 */
    AmlReportRecordDO markSubmitted(Long id, String receiptNo, String operator);
}
