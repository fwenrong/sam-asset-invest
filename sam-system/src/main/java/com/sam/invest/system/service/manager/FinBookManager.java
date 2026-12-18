package com.sam.invest.system.service.manager;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.sam.invest.system.dal.dataobject.FinLedgerBookDO;
import com.sam.invest.system.dal.mysql.FinLedgerBookMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * 多法人财务账套原子事务 Manager。
 */
@Component
@RequiredArgsConstructor
public class FinBookManager {

    private final FinLedgerBookMapper bookMapper;

    @Transactional(rollbackFor = Exception.class)
    public FinLedgerBookDO saveBookAtomically(FinLedgerBookDO req, String operator, boolean isUpdate) {
        if (isUpdate) {
            bookMapper.update(null, new LambdaUpdateWrapper<FinLedgerBookDO>()
                    .eq(FinLedgerBookDO::getId, req.getId())
                    .set(StringUtils.hasText(req.getBookName()), FinLedgerBookDO::getBookName, req.getBookName())
                    .set(StringUtils.hasText(req.getLegalEntityName()), FinLedgerBookDO::getLegalEntityName, req.getLegalEntityName())
                    .set(req.getUnifiedCreditCode() != null, FinLedgerBookDO::getUnifiedCreditCode, req.getUnifiedCreditCode())
                    .set(req.getPbocOrgCode() != null, FinLedgerBookDO::getPbocOrgCode, req.getPbocOrgCode())
                    .set(req.getFiscalYear() != null, FinLedgerBookDO::getFiscalYear, req.getFiscalYear())
                    .set(req.getAmlLargePersonFen() != null, FinLedgerBookDO::getAmlLargePersonFen, req.getAmlLargePersonFen())
                    .set(req.getAmlLargeInstFen() != null, FinLedgerBookDO::getAmlLargeInstFen, req.getAmlLargeInstFen())
                    .set(req.getAmlSplitWindowHours() != null, FinLedgerBookDO::getAmlSplitWindowHours, req.getAmlSplitWindowHours())
                    .set(req.getAmlDormantDays() != null, FinLedgerBookDO::getAmlDormantDays, req.getAmlDormantDays())
                    .set(req.getStatus() != null, FinLedgerBookDO::getStatus, req.getStatus())
                    .set(req.getRemark() != null, FinLedgerBookDO::getRemark, req.getRemark())
                    .set(FinLedgerBookDO::getUpdater, operator));
            return bookMapper.selectById(req.getId());
        }
        bookMapper.insert(req);
        return bookMapper.selectById(req.getId());
    }
}
