package com.sam.invest.ta.service.port;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 分红参数报盘端口（OFD 06）：由 sam-dividend 实现并注入，保持 sam-ta → sam-dividend 零反向依赖。
 */
public interface OfdDividendParamPort {

    record DividendParamRecord(
            String planNo,
            String productCode,
            LocalDate recordDate,
            LocalDate exNavDate,
            LocalDate payDate,
            BigDecimal dividendPerUnit,
            Integer method,
            String status
    ) {
    }

    /** 查询指定业务日（为空时返回近期有效方案）与产品 ID 下的分红参数列表 */
    List<DividendParamRecord> listDividendParams(LocalDate bizDate, Long productId);

    /** 导入外部 TA 下发的 06 分红参数，按方案号幂等落库（返回 CREATED / UPDATED / SKIPPED） */
    String upsertDividendPlanFromOfd(DividendParamRecord record, String operator);
}
