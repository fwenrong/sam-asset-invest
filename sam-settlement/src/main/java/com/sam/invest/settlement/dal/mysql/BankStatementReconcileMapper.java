package com.sam.invest.settlement.dal.mysql;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.settlement.dal.dataobject.BankStatementReconcileDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface BankStatementReconcileMapper extends BaseMapper<BankStatementReconcileDO> {
}
