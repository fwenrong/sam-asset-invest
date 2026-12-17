package com.sam.invest.ta.service;

import java.time.LocalDate;
import java.util.Map;

/**
 * 中登 / 外接 TA SFTP 与前置机定时自动收发服务。
 */
public interface OfdSftpService {

    /** 查询 SFTP / 前置机通道状态与待处理文件清单（凭据脱敏） */
    Map<String, Object> getSftpStatus();

    /** 打包并推送指定业务日的申请报盘（A1/01/03）与 OFDINDEX 索引文件到 SFTP / 前置机 */
    Map<String, Object> pushDailyBatch(LocalDate bizDate, boolean includeA1, boolean include01,
                                       boolean include03, String format, String operator);

    /** 扫描 SFTP / 前置机接收目录，校验 OFDINDEX 后按依赖顺序自动导入（05→06→A2→02→04）并归档 */
    Map<String, Object> pullAndProcess(String operator);
}
