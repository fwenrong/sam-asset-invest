package com.sam.invest.system.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.system.dal.dataobject.ApprovalPolicyDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface ApprovalPolicyMapper extends BaseMapper<ApprovalPolicyDO> {

    default ApprovalPolicyDO selectByActionType(String actionType) {
        return selectOne(new LambdaQueryWrapper<ApprovalPolicyDO>()
                .eq(ApprovalPolicyDO::getActionType, actionType));
    }
}
