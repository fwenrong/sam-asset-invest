package com.sam.invest.dividend.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.dividend.dal.dataobject.DividendMethodChangeDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface DividendMethodChangeMapper extends BaseMapper<DividendMethodChangeDO> {

    default DividendMethodChangeDO selectByClientReqId(String clientReqId) {
        return selectOne(new LambdaQueryWrapper<DividendMethodChangeDO>()
                .eq(DividendMethodChangeDO::getClientReqId, clientReqId));
    }
}
