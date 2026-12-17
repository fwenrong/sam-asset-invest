package com.sam.invest.holding.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.holding.controller.vo.HoldingPageReqVO;
import com.sam.invest.holding.controller.vo.HoldingRespVO;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.trade.service.port.TradeHoldingPort;

import java.math.BigDecimal;
import java.time.LocalDate;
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
     * 在已持有行锁的持仓实体上同步应用份额扣减与在途冻结份额解冻（TA 赎回确认原子操作）。
     */
    void applyDeltaAndUnfreeze(com.sam.invest.holding.dal.dataobject.HoldingDO locked,
                               BigDecimal deltaShares, Long deltaCost, BigDecimal unfreezeShares);

    /** 新增持仓份额批次（申购/再投确认登记写入，用于 FIFO 持有期费率计算） */
    void addLot(Long customerId, Long productId, String confirmNo, LocalDate bizDate, BigDecimal shares);

    /** 红冲调账按确认编号/后进先出扣减持仓批次 */
    void deductLotForReversal(Long customerId, Long productId, String confirmNo, BigDecimal sharesToRemove);

    /** 清盘结算：持仓行锁内校验无冻结在途份额并清零总份额、持仓成本与剩余持有批次 */
    void clearHoldingForLiquidation(com.sam.invest.holding.dal.dataobject.HoldingDO locked, String operator);

    /** FIFO 试算或实际扣减持仓批次并计算赎回费（含持有期阶梯与惩罚性费率） */
    TradeHoldingPort.RedeemFeeEstimate calcOrConsumeRedeemLots(ProductDO product, Long customerId,
                                                                 Long amountFen, BigDecimal redeemShares,
                                                                 LocalDate refDate, boolean commitDeduction);

    /**
     * 应用持仓变动（申购确认加仓 / 赎回确认减仓），幂等由调用方（TA 确认事务）保证。
     *
     * @param deltaShares 变动份额（正-加仓 负-减仓）
     * @param deltaCost   变动成本（分；申购为确认金额，赎回按比例结转出）
     */
    void applyChange(Long customerId, Long productId, java.math.BigDecimal deltaShares, java.lang.Long deltaCost);

    /** 持仓分页（市值/浮盈按产品最新净值实时计算，红涨绿跌） */
    PageResult<HoldingRespVO> getHoldingPage(Long customerId, Long productId, int pageNo, int pageSize);

    /** 多条件持仓分页（支持客户/代码/产品名称及总份额、浮动盈亏、盈亏比例区间过滤） */
    PageResult<HoldingRespVO> getHoldingPage(HoldingPageReqVO reqVO);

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

    /** 更新客户×产品的默认分红方式（0-现金分红 1-红利再投） */
    void updateDividendMethod(Long customerId, Long productId, Integer dividendMethod);

    /** 查询指定产品有效总持仓份额 */
    BigDecimal sumProductTotalShares(Long productId);

    /** 判断指定产品在目标日期是否存在历史持仓快照 */
    boolean hasProductSnapshot(Long productId, LocalDate snapshotDate);

    /** 查询指定产品在目标日期历史持仓快照的总份额 */
    BigDecimal sumProductSnapshotShares(Long productId, LocalDate snapshotDate);

    /** 在持仓行锁内增减货币基金未付收益 */
    void addUnpaidYield(com.sam.invest.holding.dal.dataobject.HoldingDO locked, BigDecimal deltaYield);

    /** 在持仓行锁内清零货币基金未付收益 */
    void clearUnpaidYield(com.sam.invest.holding.dal.dataobject.HoldingDO locked);

    /** 游标分块读取存在未付收益的持仓（unpaid_yield > 0） */
    List<com.sam.invest.holding.dal.dataobject.HoldingDO> listHoldingsWithUnpaidYieldByProductAfterId(
            Long productId, Long afterId, int limit);

    /** 生成每日日终持仓快照（按日期幂等覆盖/更新），返回生成统计摘要 */
    java.util.Map<String, Object> generateDailySnapshots(LocalDate snapshotDate, String operator);

    /** 分页查询历史每日持仓快照（受机构与产品线数据权限过滤） */
    PageResult<com.sam.invest.holding.dal.dataobject.HoldingSnapshotDO> getSnapshotPage(
            LocalDate snapshotDate, Long customerId, Long productId, String keyword, int pageNo, int pageSize);

    /** 汇总指定快照日的总市值、总成本与浮动盈亏（受机构数据权限过滤） */
    java.util.Map<String, Object> getSnapshotSummary(LocalDate snapshotDate);
}
