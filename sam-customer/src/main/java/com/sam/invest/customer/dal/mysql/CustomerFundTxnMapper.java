package com.sam.invest.customer.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.customer.dal.dataobject.CustomerFundTxnDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface CustomerFundTxnMapper extends BaseMapper<CustomerFundTxnDO> {

    default Page<CustomerFundTxnDO> selectPage(Long customerId, Long accountId, int pageNo, int pageSize) {
        return selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<CustomerFundTxnDO>()
                        .eq(customerId != null, CustomerFundTxnDO::getCustomerId, customerId)
                        .eq(accountId != null, CustomerFundTxnDO::getAccountId, accountId)
                        .orderByDesc(CustomerFundTxnDO::getId));
    }

    default java.util.List<CustomerFundTxnDO> selectPayoutEntriesByBillNo(String billNo) {
        return selectList(new LambdaQueryWrapper<CustomerFundTxnDO>()
                .eq(CustomerFundTxnDO::getBillNo, billNo)
                .in(CustomerFundTxnDO::getBizType,
                        "REDEEM_INFLOW", "DIVIDEND_INFLOW", "LIQUIDATE_INFLOW",
                        "RAISE_FAIL_REFUND", "PAYOUT_BOUNCE_REVERSAL")
                .orderByAsc(CustomerFundTxnDO::getId));
    }
}
