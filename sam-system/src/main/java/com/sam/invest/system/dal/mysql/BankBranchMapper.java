package com.sam.invest.system.dal.mysql;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.system.dal.dataobject.BankBranchDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface BankBranchMapper extends BaseMapper<BankBranchDO> {
}
