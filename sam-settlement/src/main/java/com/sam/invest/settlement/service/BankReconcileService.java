package com.sam.invest.settlement.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.settlement.controller.flow.vo.BankReconcileImportReqVO;
import com.sam.invest.settlement.dal.dataobject.BankStatementReconcileDO;

import java.time.LocalDate;
import java.util.Map;

/**
 * 三方银行对账单导入与自动勾兑服务。
 */
public interface BankReconcileService {

    /** 导入外部银行对账单（CSV/明细列表）并自动完成单据/流水三方勾兑 */
    Map<String, Object> importAndReconcile(BankReconcileImportReqVO reqVO, String operator);

    /** 日终对账调度/手工复核：重算未平账记录与当日系统单据覆盖差异 */
    Map<String, Object> runAutoReconcile(LocalDate statementDate, String operator);

    /** 分页查询对账勾兑结果 */
    PageResult<BankStatementReconcileDO> getReconcilePage(LocalDate statementDate, String matchStatus,
                                                          Integer resolved, String batchNo,
                                                          int pageNo, int pageSize);

    /** 人工平账核销（可关联单据或挂账/差异核销） */
    BankStatementReconcileDO resolve(Long id, Long billId, String remark, String operator);
}
