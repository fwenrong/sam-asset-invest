package com.sam.invest.ta.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.ta.dal.dataobject.LedgerAggRow;
import com.sam.invest.ta.dal.dataobject.ShareLedgerEntryDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 份额台账分录 Mapper。
 */
@Mapper
public interface ShareLedgerEntryMapper extends BaseMapper<ShareLedgerEntryDO> {

    default List<ShareLedgerEntryDO> selectByCustomerProduct(Long customerId, Long productId) {
        return selectList(new LambdaQueryWrapper<ShareLedgerEntryDO>()
                .eq(ShareLedgerEntryDO::getCustomerId, customerId)
                .eq(ShareLedgerEntryDO::getProductId, productId)
                .orderByAsc(ShareLedgerEntryDO::getId));
    }

    /** 客户×产品维度聚合台账余额（日终核对用，避免百万级分录全量加载） */
    @Select("SELECT customer_id AS customerId, product_id AS productId, "
            + "SUM(change_shares) AS totalShares "
            + "FROM share_ledger_entry WHERE deleted = 0 "
            + "GROUP BY customer_id, product_id")
    List<LedgerAggRow> aggregateShares();

    /** 分页查询（台账页） */
    default com.baomidou.mybatisplus.extension.plugins.pagination.Page<ShareLedgerEntryDO> selectPage(
            com.sam.invest.common.pojo.PageParam pageParam, Integer bizType) {
        return selectPage(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(
                        pageParam.getPageNo(), pageParam.getPageSize()),
                new LambdaQueryWrapper<ShareLedgerEntryDO>()
                        .eq(bizType != null, ShareLedgerEntryDO::getBizType, bizType)
                        .orderByDesc(ShareLedgerEntryDO::getId));
    }
}
