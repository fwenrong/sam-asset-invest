package com.sam.invest.system.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.system.dal.dataobject.FinLedgerBookDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface FinLedgerBookMapper extends BaseMapper<FinLedgerBookDO> {

    default FinLedgerBookDO selectByBookCode(String bookCode) {
        return selectOne(new LambdaQueryWrapper<FinLedgerBookDO>()
                .eq(FinLedgerBookDO::getBookCode, bookCode)
                .last("LIMIT 1"));
    }

    default FinLedgerBookDO selectActiveByOrgCode(String orgCode) {
        return selectOne(new LambdaQueryWrapper<FinLedgerBookDO>()
                .eq(FinLedgerBookDO::getOrgCode, orgCode)
                .eq(FinLedgerBookDO::getStatus, 0)
                .orderByAsc(FinLedgerBookDO::getId)
                .last("LIMIT 1"));
    }

    default List<FinLedgerBookDO> selectAllOrdered() {
        return selectList(new LambdaQueryWrapper<FinLedgerBookDO>()
                .orderByAsc(FinLedgerBookDO::getId));
    }
}
