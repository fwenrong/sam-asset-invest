package com.sam.invest.settlement.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.settlement.dal.dataobject.FinVoucherEntryDO;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.dal.mysql.FinVoucherEntryMapper;
import com.sam.invest.settlement.service.manager.FinVoucherManager;
import com.sam.invest.system.dal.dataobject.FinLedgerBookDO;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.FinLedgerBookService;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.system.service.scope.DataScopeServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class FinVoucherServiceImpl implements FinVoucherService {

    private final FinVoucherEntryMapper voucherMapper;
    private final FinVoucherManager voucherManager;
    private final SerialService serialService;
    private final DataScopeService dataScopeService;
    private final FinLedgerBookService ledgerBookService;

    @Override
    public void postPurchaseArrivalVoucher(SettlementBillDO bill, String operator) {
        if (bill == null || bill.getAmount() == null || bill.getAmount() <= 0) {
            return;
        }
        String book = resolveBook(bill.getBookCode(), bill.getOrgCode());
        voucherManager.postBalancedPairAtomically(
                nextVoucherNo(), book, bill.getOrgCode(), LocalDate.now(),
                "PURCHASE_ARRIVAL", bill.getBillNo(), bill.getProductId(), bill.getCustomerId(),
                "100201", "银行存款-募集专户",
                "200101", "应付客户待确权申购款",
                bill.getAmount(),
                "申购缴款到账 [" + bill.getBillNo() + "] 订单 " + (bill.getOrderNo() != null ? bill.getOrderNo() : ""),
                operator, true);
    }

    @Override
    public void postPayoutSettledVoucher(SettlementBillDO bill, String operator) {
        if (bill == null || bill.getAmount() == null || bill.getAmount() <= 0) {
            return;
        }
        boolean isFee = Integer.valueOf(4).equals(bill.getSourceType());
        String book = resolveBook(bill.getBookCode(), bill.getOrgCode());
        String debitCode = isFee ? "220101" : "200201";
        String debitName = isFee ? "应付管理托管及销售服务费" : "应付客户赎回及分红返款";
        String vType = isFee ? "FEE_SETTLED" : "PAYOUT_SETTLED";
        voucherManager.postBalancedPairAtomically(
                nextVoucherNo(), book, bill.getOrgCode(), LocalDate.now(),
                vType, bill.getBillNo(), bill.getProductId(), bill.getCustomerId(),
                debitCode, debitName,
                "100202", "银行存款-产品专户",
                bill.getAmount(),
                (isFee ? "产品费用划付核销 [" : "返款到账核销 [") + bill.getBillNo() + "]",
                operator, false);
    }

    @Override
    public void postBounceReversalVoucher(SettlementBillDO bill, String reversalNo, String operator) {
        if (bill == null || bill.getAmount() == null || bill.getAmount() <= 0) {
            return;
        }
        boolean isFee = Integer.valueOf(4).equals(bill.getSourceType());
        String book = resolveBook(bill.getBookCode(), bill.getOrgCode());
        String creditCode = isFee ? "220101" : "200201";
        String creditName = isFee ? "应付管理托管及销售服务费" : "应付客户赎回及分红返款";
        voucherManager.postBalancedPairAtomically(
                nextVoucherNo(), book, bill.getOrgCode(), LocalDate.now(),
                "PAYOUT_BOUNCE_REV", reversalNo, bill.getProductId(), bill.getCustomerId(),
                "100202", "银行存款-产品专户",
                creditCode, creditName,
                bill.getAmount(),
                "跨日退票冲正回流 [" + reversalNo + "] 原单 " + bill.getBillNo(),
                operator, true);
    }

    @Override
    public void postFeeAccrualVoucher(String bookCode, String orgCode, LocalDate accrualDate,
                                      Long productId, String productCode, long totalFeeFen, String operator) {
        if (totalFeeFen <= 0) {
            return;
        }
        String book = resolveBook(bookCode, orgCode);
        String sourceKey = (productCode != null ? productCode : productId) + ":" + accrualDate;
        voucherManager.postBalancedPairAtomically(
                nextVoucherNo(), book, orgCode, accrualDate,
                "FEE_ACCRUAL", sourceKey, productId, null,
                "640101", "基金运营管理与服务费用",
                "220101", "应付管理托管及销售服务费",
                totalFeeFen,
                "产品费用日计提 [" + sourceKey + "]",
                operator, true);
    }

    @Override
    public PageResult<FinVoucherEntryDO> getVoucherPage(String bookCode, String voucherType,
                                                        LocalDate beginDate, LocalDate endDate,
                                                        String keyword, int pageNo, int pageSize) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        String effectiveBook = resolveQueryBook(bookCode, scope);
        LambdaQueryWrapper<FinVoucherEntryDO> qw = new LambdaQueryWrapper<FinVoucherEntryDO>()
                .eq(StringUtils.hasText(effectiveBook), FinVoucherEntryDO::getBookCode, effectiveBook)
                .eq(!scope.isAllOrg() && !StringUtils.hasText(effectiveBook) && !scope.isBookRestricted(),
                        FinVoucherEntryDO::getBookCode, scope.getBookCode())
                .in(!StringUtils.hasText(effectiveBook) && scope.isBookRestricted(),
                        FinVoucherEntryDO::getBookCode, scope.getAllowedBookCodes())
                .eq(StringUtils.hasText(voucherType), FinVoucherEntryDO::getVoucherType, voucherType)
                .ge(beginDate != null, FinVoucherEntryDO::getBizDate, beginDate)
                .le(endDate != null, FinVoucherEntryDO::getBizDate, endDate)
                .and(StringUtils.hasText(keyword), w -> w
                        .like(FinVoucherEntryDO::getVoucherNo, keyword)
                        .or().like(FinVoucherEntryDO::getSourceBizNo, keyword)
                        .or().like(FinVoucherEntryDO::getSummary, keyword))
                .orderByDesc(FinVoucherEntryDO::getId);
        Page<FinVoucherEntryDO> page = voucherMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    public Map<String, Object> getTrialBalance(String bookCode, LocalDate beginDate, LocalDate endDate) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        String effectiveBook = resolveQueryBook(bookCode, scope);
        if (!StringUtils.hasText(effectiveBook)) {
            effectiveBook = StringUtils.hasText(scope.getBookCode())
                    ? scope.getBookCode() : DataScopeInfo.DEFAULT_BOOK;
        }
        FinLedgerBookDO bookInfo = ledgerBookService.getByBookCode(effectiveBook);
        List<FinVoucherEntryMapper.TrialBalanceRow> rows = voucherMapper.aggregateTrialBalance(
                effectiveBook, beginDate, endDate);
        long totalDebit = 0L;
        long totalCredit = 0L;
        long totalEntries = 0L;
        for (FinVoucherEntryMapper.TrialBalanceRow r : rows) {
            totalDebit += r.getDebitTotal() != null ? r.getDebitTotal() : 0L;
            totalCredit += r.getCreditTotal() != null ? r.getCreditTotal() : 0L;
            totalEntries += r.getEntryCount() != null ? r.getEntryCount() : 0L;
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("bookCode", effectiveBook);
        res.put("bookName", bookInfo != null ? bookInfo.getBookName() : effectiveBook);
        res.put("legalEntityName", bookInfo != null ? bookInfo.getLegalEntityName() : "");
        res.put("orgCode", bookInfo != null ? bookInfo.getOrgCode() : scope.getOrgCode());
        res.put("totalDebitFen", totalDebit);
        res.put("totalCreditFen", totalCredit);
        res.put("entryCount", totalEntries);
        res.put("balanced", totalDebit == totalCredit);
        res.put("subjects", rows);
        return res;
    }

    private String resolveQueryBook(String requestedBookCode, DataScopeInfo scope) {
        if (StringUtils.hasText(requestedBookCode)) {
            String norm = requestedBookCode.trim().toUpperCase();
            dataScopeService.checkBook(norm);
            return norm;
        }
        return scope.isAllOrg() ? null : scope.getBookCode();
    }

    private String resolveBook(String explicitBook, String orgCode) {
        if (StringUtils.hasText(explicitBook)) {
            return explicitBook.trim().toUpperCase();
        }
        return ledgerBookService.resolveBookCodeByOrg(DataScopeServiceImpl.normalizeOrg(orgCode));
    }

    private String nextVoucherNo() {
        String key = serialService.dateKey("PZ");
        return key + serialService.nextFormatted(key, 8);
    }
}
