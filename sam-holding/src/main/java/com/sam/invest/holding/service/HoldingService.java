package com.sam.invest.holding.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.holding.controller.vo.HoldingRespVO;

import java.util.List;

/**
 * 持仓服务。
 */
public interface HoldingService {

    /**
     * 行锁读取并确保持仓行存在（SELECT ... FOR UPDATE）。
     * 必须在调用方事务内使用；同一客户×产品的并发确认在该行上串行化，
     * 使「余额校验 → 扣减/加持仓 → 台账 afterShares」成为原子操作。
     */
    com.sam.invest.holding.dal.dataobject.HoldingDO lockOrCreateHolding(Long customerId, Long productId);

    /**
     * 在已持有行锁的持仓实体上应用变动（调用方须先经 {@link #lockOrCreateHolding} 取得实体）。
     * 扣减导致负份额时抛出异常并回滚调用方事务。
     *
     * @param deltaCost 变动成本（分）
     */
    void applyDelta(com.sam.invest.holding.dal.dataobject.HoldingDO locked,
                    java.math.BigDecimal deltaShares, java.lang.Long deltaCost);

    /**
     * 应用持仓变动（申购确认加仓 / 赎回确认减仓），幂等由调用方（TA 确认事务）保证。
     *
     * @param deltaShares 变动份额（正-加仓 负-减仓）
     * @param deltaCost   变动成本（分；申购为确认金额，赎回按比例结转出）
     */
    void applyChange(Long customerId, Long productId, java.math.BigDecimal deltaShares, java.lang.Long deltaCost);

    /** 持仓分页（市值/浮盈按产品最新净值实时计算，红涨绿跌） */
    PageResult<HoldingRespVO> getHoldingPage(Long customerId, Long productId, int pageNo, int pageSize);

    /** 客户全部持仓（客户详情抽屉用） */
    List<HoldingRespVO> getHoldingsByCustomer(Long customerId);

    /** 产品全部持仓（分红扫描登记日持仓用） */
    List<HoldingRespVO> getHoldingsByProduct(Long productId);

    /** 游标分块读取产品有效持仓（shares > 0），供大规模分红生成明细用 */
    List<com.sam.invest.holding.dal.dataobject.HoldingDO> listPositiveHoldingsByProductAfterId(
            Long productId, Long afterId, int limit);

    /** 全量原始持仓（日终核对批量比对用） */
    List<com.sam.invest.holding.dal.dataobject.HoldingDO> getAllHoldings();

    /** SQL 侧台账与持仓差量核对（仅返回有差异的行，避免千万级加载 OOM） */
    List<java.util.Map<String, Object>> findHoldingLedgerDiffs();
}
