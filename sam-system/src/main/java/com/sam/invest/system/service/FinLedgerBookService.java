package com.sam.invest.system.service;

import com.sam.invest.system.dal.dataobject.FinLedgerBookDO;

import java.util.List;

/**
 * 多法人独立财务账套管理服务。
 */
public interface FinLedgerBookService {

    String DEFAULT_BOOK_CODE = "BOOK-HQ";

    List<FinLedgerBookDO> listBooks();

    FinLedgerBookDO getByBookCode(String bookCode);

    FinLedgerBookDO getCurrentUserBook();

    /** 根据机构编码解析有效账套编码（无专属配置时回退 BOOK-HQ） */
    String resolveBookCodeByOrg(String orgCode);

    /** 新增或维护独立法人账套（含反洗钱大额及监测阈值） */
    FinLedgerBookDO saveBook(FinLedgerBookDO req, String operator);
}
