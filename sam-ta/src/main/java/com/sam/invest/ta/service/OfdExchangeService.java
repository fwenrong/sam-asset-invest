package com.sam.invest.ta.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.ta.dal.dataobject.OfdExchangeLogDO;

import java.time.LocalDate;
import java.util.Map;

/**
 * 中登 / 外接 TA 报盘文件（OFD）导入导出服务。
 */
public interface OfdExchangeService {

    /** 导出 CSDSC OFD 01 申赎申请报盘文件 */
    Map<String, Object> exportApplyOfd(LocalDate tradeDate, String operator);

    /** 导出 CSDSC OFD 02 份额确认回盘文件 */
    Map<String, Object> exportConfirmOfd(LocalDate confirmDate, String operator);

    /** 导入外接 TA 回盘 OFD 02 文件并执行确认/校验勾兑 */
    Map<String, Object> importConfirmOfd(String fileName, String content, String operator);

    /** 导出 CSDSC OFD 03 分红派息/再投确认报盘文件 */
    Map<String, Object> exportDividendOfd(LocalDate dividendDate, Long productId, String operator);

    /** 导入外接 TA OFD 04 持仓对账明细并与系统 holding 核对份额差异 */
    Map<String, Object> reconcileHoldingOfd(String fileName, String content, String operator);

    /** 联调外接 TA 机构：签名发送 OFD 01 申请报盘，若返回 02 回盘则自动闭环确认登记 */
    Map<String, Object> dispatchApplyToExternalTa(LocalDate tradeDate, String endpointOverride, String operator);

    /** 查询 OFD 报盘交换记录 */
    PageResult<OfdExchangeLogDO> getLogPage(String fileType, String direction, int pageNo, int pageSize);
}
