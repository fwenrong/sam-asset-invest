package com.sam.invest.settlement.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.settlement.dal.dataobject.FinVoucherEntryDO;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;

import java.time.LocalDate;
import java.util.Map;

/**
 * 多法人独立财务账套复式凭证与试算平衡服务。
 */
public interface FinVoucherService {

    /** 申购缴款到账记账凭证（借 募集专户存款 / 贷 客户应确权申购款） */
    void postPurchaseArrivalVoucher(SettlementBillDO bill, String operator);

    /** 返款完成或费用划付核销凭证（借 应付返款或应付费用 / 贷 产品专户存款） */
    void postPayoutSettledVoucher(SettlementBillDO bill, String operator);

    /** 跨日退票冲正记账凭证（借 产品专户存款 / 贷 应付退票重划款） */
    void postBounceReversalVoucher(SettlementBillDO bill, String reversalNo, String operator);

    /** 产品费用日计提记账凭证（借 运营管理费用 / 贷 应付管理托管销售服务费） */
    void postFeeAccrualVoucher(String bookCode, String orgCode, LocalDate accrualDate,
                               Long productId, String productCode, long totalFeeFen, String operator);

    /** 按账套隔离分页查询财务凭证分录 */
    PageResult<FinVoucherEntryDO> getVoucherPage(String bookCode, String voucherType,
                                                 LocalDate beginDate, LocalDate endDate,
                                                 String keyword, int pageNo, int pageSize);

    /** 按独立账套生成科目试算平衡表（借贷平衡校验，不混账） */
    Map<String, Object> getTrialBalance(String bookCode, LocalDate beginDate, LocalDate endDate);
}
