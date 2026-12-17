package com.sam.invest.ta.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.ta.dal.dataobject.OfdExchangeLogDO;
import com.sam.invest.ta.service.ofd.OfdFixedCodec;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 中登 / 外接 TA 报盘文件（OFD）导入导出与自动交换服务。
 *
 * <p>支持管道符简化格式（{@code PIPE}）与中登标准定长 ASCII/GBK 格式（{@code FIXED_GBK}），
 * 覆盖账户类报文（{@code A1}/{@code A2}）、交易类报文（{@code 01}/{@code 02}/{@code 03}/{@code 04}）、
 * 参数类报文（{@code 05} 净值 / {@code 06} 分红）及索引文件（{@code OFDINDEX}）。
 */
public interface OfdExchangeService {

    /** 导出 CSDSC OFD 01 申赎申请报盘文件（默认 PIPE 兼容既有接口） */
    Map<String, Object> exportApplyOfd(LocalDate tradeDate, String operator);

    /** 按指定格式导出 CSDSC OFD 01 申赎申请报盘文件（PIPE / FIXED_GBK） */
    Map<String, Object> exportApplyOfd(LocalDate tradeDate, String format, String operator);

    /** 导出 CSDSC OFD 02 份额确认回盘文件 */
    Map<String, Object> exportConfirmOfd(LocalDate confirmDate, String operator);

    /** 按指定格式导出 CSDSC OFD 02 份额确认回盘文件（PIPE / FIXED_GBK） */
    Map<String, Object> exportConfirmOfd(LocalDate confirmDate, String format, String operator);

    /** 导入外接 TA 回盘 OFD 02 文件并执行确认/校验勾兑（自动识别定长 GBK 与分隔符格式） */
    Map<String, Object> importConfirmOfd(String fileName, String content, String operator);

    /** 指定交换渠道导入 OFD 02 回盘 */
    Map<String, Object> importConfirmOfd(String fileName, String content, String channelMode, String operator);

    /** 导出 CSDSC OFD 03 分红派息/再投确认报盘文件 */
    Map<String, Object> exportDividendOfd(LocalDate dividendDate, Long productId, String operator);

    /** 按指定格式导出 CSDSC OFD 03 分红报盘文件（PIPE / FIXED_GBK） */
    Map<String, Object> exportDividendOfd(LocalDate dividendDate, Long productId, String format, String operator);

    /** 导入外接 TA OFD 04 持仓对账明细并与系统 holding 核对份额差异（自动识别定长 GBK 与分隔符格式） */
    Map<String, Object> reconcileHoldingOfd(String fileName, String content, String operator);

    /** 指定交换渠道导入 OFD 04 持仓对账 */
    Map<String, Object> reconcileHoldingOfd(String fileName, String content, String channelMode, String operator);

    /** 导出中登 OFD A1 账户申请报盘（OPEN-开户 / CLOSE-销户 / MODIFY-变更 / ALL-全量） */
    Map<String, Object> exportAccountOfd(String actionType, LocalDate bizDate, String format, String operator);

    /** 导入中登 OFD A2 账户确认回盘并回写客户中登基金账号与账户状态 */
    Map<String, Object> importAccountConfirmOfd(String fileName, String content, String channelMode, String operator);

    /** 导出中登 OFD 05 基金净值参数报盘 */
    Map<String, Object> exportNavParamOfd(LocalDate navDate, String format, String operator);

    /** 导入中登 OFD 05 基金净值参数报盘（以正式净值源 ofd-05 落库） */
    Map<String, Object> importNavParamOfd(String fileName, String content, String channelMode, String operator);

    /** 导出中登 OFD 06 基金分红参数报盘 */
    Map<String, Object> exportDividendParamOfd(LocalDate bizDate, Long productId, String format, String operator);

    /** 导入中登 OFD 06 基金分红参数报盘 */
    Map<String, Object> importDividendParamOfd(String fileName, String content, String channelMode, String operator);

    /** 生成并记录 OFDINDEX 索引文件 */
    Map<String, Object> exportOfdIndex(LocalDate bizDate, List<OfdFixedCodec.IndexEntry> entries,
                                       String format, String channelMode, String operator);

    /** 校验 OFDINDEX 索引文件与目录文件清单的记录数、字节大小及 SHA-256 摘要 */
    Map<String, Object> verifyOfdIndex(String indexContent, Map<String, byte[]> fileBytesByName);

    /** 联调外接 TA 机构：签名发送 OFD 01 申请报盘，若返回 02 回盘则自动闭环确认登记 */
    Map<String, Object> dispatchApplyToExternalTa(LocalDate tradeDate, String endpointOverride, String operator);

    /** 查询 OFD 报盘交换记录 */
    PageResult<OfdExchangeLogDO> getLogPage(String fileType, String direction, int pageNo, int pageSize);
}
