package com.sam.invest.system.service.scope;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.system.dal.dataobject.FinLedgerBookDO;
import com.sam.invest.system.dal.mysql.FinLedgerBookMapper;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.FinLedgerBookService;
import com.sam.invest.system.service.manager.FinBookManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;

@Service
@RequiredArgsConstructor
public class FinLedgerBookServiceImpl implements FinLedgerBookService {

    private final FinLedgerBookMapper bookMapper;
    private final FinBookManager finBookManager;
    private final DataScopeService dataScopeService;

    @Override
    public List<FinLedgerBookDO> listBooks() {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        if (scope.isAllOrg()) {
            return bookMapper.selectAllOrdered();
        }
        return bookMapper.selectList(new LambdaQueryWrapper<FinLedgerBookDO>()
                .and(w -> w.eq(FinLedgerBookDO::getOrgCode, scope.getOrgCode())
                        .or(scope.isBookRestricted(), x -> x.in(FinLedgerBookDO::getBookCode, scope.getAllowedBookCodes())))
                .orderByAsc(FinLedgerBookDO::getId));
    }

    @Override
    public FinLedgerBookDO getByBookCode(String bookCode) {
        if (!StringUtils.hasText(bookCode)) {
            return getCurrentUserBook();
        }
        FinLedgerBookDO book = bookMapper.selectByBookCode(bookCode.trim().toUpperCase());
        if (book == null) {
            throw new ServiceException(404, "财务账套不存在：" + bookCode);
        }
        dataScopeService.checkBook(book.getBookCode());
        return book;
    }

    @Override
    public FinLedgerBookDO getCurrentUserBook() {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        String bookCode = StringUtils.hasText(scope.getBookCode())
                ? scope.getBookCode() : resolveBookCodeByOrg(scope.getOrgCode());
        FinLedgerBookDO book = bookMapper.selectByBookCode(bookCode);
        if (book != null) {
            return book;
        }
        return bookMapper.selectByBookCode(DEFAULT_BOOK_CODE);
    }

    @Override
    public String resolveBookCodeByOrg(String orgCode) {
        String normOrg = DataScopeServiceImpl.normalizeOrg(orgCode);
        FinLedgerBookDO active = bookMapper.selectActiveByOrgCode(normOrg);
        if (active != null && StringUtils.hasText(active.getBookCode())) {
            return active.getBookCode();
        }
        return DEFAULT_BOOK_CODE;
    }

    @Override
    public FinLedgerBookDO saveBook(FinLedgerBookDO req, String operator) {
        if (req.getId() != null) {
            FinLedgerBookDO existed = bookMapper.selectById(req.getId());
            if (existed == null) {
                throw new ServiceException(404, "财务账套不存在");
            }
            dataScopeService.checkBook(existed.getBookCode());
            return finBookManager.saveBookAtomically(req, operator, true);
        }
        if (!StringUtils.hasText(req.getBookCode()) || !StringUtils.hasText(req.getBookName())
                || !StringUtils.hasText(req.getLegalEntityName())) {
            throw new ServiceException(400, "账套编码、账套名称与法人机构全称不能为空");
        }
        String code = req.getBookCode().trim().toUpperCase();
        if (bookMapper.selectByBookCode(code) != null) {
            throw new ServiceException(409, "账套编码已存在：" + code);
        }
        String org = DataScopeServiceImpl.normalizeOrg(req.getOrgCode());
        dataScopeService.checkOrg(org);
        req.setBookCode(code);
        req.setOrgCode(org);
        req.setBaseCurrency(StringUtils.hasText(req.getBaseCurrency()) ? req.getBaseCurrency().trim().toUpperCase() : "CNY");
        req.setFiscalYear(req.getFiscalYear() != null ? req.getFiscalYear() : java.time.LocalDate.now().getYear());
        req.setAccountingStandard(StringUtils.hasText(req.getAccountingStandard()) ? req.getAccountingStandard().trim() : "CAS_FUND");
        req.setAmlLargePersonFen(req.getAmlLargePersonFen() != null && req.getAmlLargePersonFen() > 0 ? req.getAmlLargePersonFen() : 50_000_000L);
        req.setAmlLargeInstFen(req.getAmlLargeInstFen() != null && req.getAmlLargeInstFen() > 0 ? req.getAmlLargeInstFen() : 200_000_000L);
        req.setAmlSplitWindowHours(req.getAmlSplitWindowHours() != null && req.getAmlSplitWindowHours() > 0 ? req.getAmlSplitWindowHours() : 24);
        req.setAmlDormantDays(req.getAmlDormantDays() != null && req.getAmlDormantDays() > 0 ? req.getAmlDormantDays() : 90);
        req.setStatus(req.getStatus() != null ? req.getStatus() : 0);
        req.setCreator(operator);
        req.setUpdater(operator);
        return finBookManager.saveBookAtomically(req, operator, false);
    }
}
