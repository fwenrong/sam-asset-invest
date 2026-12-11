package com.sam.invest.system.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.system.dal.dataobject.ApprovalRequestDO;
import com.sam.invest.system.enums.ApprovalStatus;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface ApprovalRequestMapper extends BaseMapper<ApprovalRequestDO> {

    default ApprovalRequestDO selectPendingByBizKey(String actionType, String bizKey) {
        return selectOne(new LambdaQueryWrapper<ApprovalRequestDO>()
                .eq(ApprovalRequestDO::getActionType, actionType)
                .eq(ApprovalRequestDO::getBizKey, bizKey)
                .eq(ApprovalRequestDO::getStatus, ApprovalStatus.PENDING)
                .last("LIMIT 1"));
    }
}
