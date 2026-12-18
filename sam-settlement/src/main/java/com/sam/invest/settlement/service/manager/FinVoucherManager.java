package com.sam.invest.settlement.service.manager;

import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.settlement.dal.dataobject.FinVoucherEntryDO;
import com.sam.invest.settlement.dal.mysql.FinVoucherEntryMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;

/**
 * 多账套复式财务凭证原子事务 Manager：强制校验借贷相等后双分录落库。
 */
@Component
@RequiredArgsConstructor
public class FinVoucherManager {

    private final FinVoucherEntryMapper voucherMapper;

    @Transactional(rollbackFor = Exception.class)
    public void postBalancedPairAtomically(String voucherNo, String bookCode, String orgCode,
                                           LocalDate bizDate, String voucherType, String sourceBizNo,
                                           Long productId, Long customerId,
                                           String debitCode, String debitName,
                                           String creditCode, String creditName,
                                           long amountFen, String summary, String operator,
                                           boolean idempotentBySource) {
        if (amountFen <= 0) {
            return;
        }
        if (idempotentBySource && voucherMapper.existsBySourceAndType(sourceBizNo, voucherType)) {
            return;
        }
        if (debitCode == null || creditCode == null || debitCode.equals(creditCode)) {
            throw new ServiceException(400, "凭证借贷科目不能相同");
        }
        LocalDate useDate = bizDate != null ? bizDate : LocalDate.now();
        String useBook = (bookCode == null || bookCode.isBlank()) ? "BOOK-HQ" : bookCode.trim().toUpperCase();
        String useOrg = (orgCode == null || orgCode.isBlank()) ? "HQ" : orgCode.trim().toUpperCase();

        FinVoucherEntryDO debit = buildEntry(voucherNo, useBook, useOrg, useDate, voucherType, sourceBizNo,
                productId, customerId, debitCode, debitName, "D", amountFen, summary, operator);
        FinVoucherEntryDO credit = buildEntry(voucherNo, useBook, useOrg, useDate, voucherType, sourceBizNo,
                productId, customerId, creditCode, creditName, "C", amountFen, summary, operator);
        voucherMapper.insert(debit);
        voucherMapper.insert(credit);
    }

    private FinVoucherEntryDO buildEntry(String voucherNo, String bookCode, String orgCode, LocalDate bizDate,
                                         String voucherType, String sourceBizNo, Long productId, Long customerId,
                                         String subjectCode, String subjectName, String dcFlag,
                                         long amountFen, String summary, String operator) {
        FinVoucherEntryDO e = new FinVoucherEntryDO();
        e.setVoucherNo(voucherNo);
        e.setBookCode(bookCode);
        e.setOrgCode(orgCode);
        e.setBizDate(bizDate);
        e.setVoucherType(voucherType);
        e.setSourceBizNo(sourceBizNo);
        e.setProductId(productId);
        e.setCustomerId(customerId);
        e.setSubjectCode(subjectCode);
        e.setSubjectName(subjectName);
        e.setDcFlag(dcFlag);
        e.setAmount(amountFen);
        e.setSummary(summary != null && summary.length() > 235 ? summary.substring(0, 235) : summary);
        e.setPostedBy(operator);
        e.setCreator(operator);
        e.setUpdater(operator);
        return e;
    }
}
