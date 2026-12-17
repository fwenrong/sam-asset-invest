package com.sam.invest.ta.service;

import com.sam.invest.common.pojo.PageParam;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.ta.dal.dataobject.ShareLedgerEntryDO;
import com.sam.invest.ta.dal.dataobject.TaConfirmDO;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * TA 份额确认登记服务。
 */
public interface TaService {

    /**
     * 份额确认（单笔）：
     * 申购 PAID → CONFIRMED（按申请日的正式净值确认份额和费用）；
     * 赎回 SUBMIT → CONFIRMED（扣减份额、写台账分录、生成返款单）。
     */
    TaConfirmDO confirmOrder(Long orderId, String operator);

    record OfdConfirmation(BigDecimal nav, BigDecimal shares, long amount, long fee) {}

    void confirmFromOfd(Long orderId, OfdConfirmation report, String operator);

    /** 份额登记：申购 CONFIRMED → REGISTERED，写台账分录并加持仓 */
    TaConfirmDO registerPurchase(Long orderId, String operator);

    /** 基金转换份额确认：双产品升序加锁、FIFO 转出、补差费率转入与双边台账记账 */
    TaConfirmDO confirmSwitch(Long switchId, String operator);

    /**
     * T+1 批量确认登记：扫描全部「已缴款」申购（确认+登记一体）与「待确认」赎回（确认）。
     *
     * @return 执行摘要：confirmedPurchase / confirmedRedeem / failed 数量
     */
    Map<String, Integer> batchConfirm(String operator);

    /** 日终核对：按台账分录重算持仓并与 holding 表比对 */
    List<Map<String, Object>> dailyCheck();

    /**
     * 红利再投登记（分红模块发放时调用）：按除息净值折算份额，
     * 写 TA 确认记录（bizType=2）+ 台账分录（bizType=2）并加持仓。
     *
     * @param reinvestAmount 再投折算金额（分）
     * @return 确认编号
     */
    String reinvestForDividend(Long planId, String planNo, Long customerId, String customerName,
                               Long productId, Long reinvestAmount, BigDecimal reinvestNav, String operator);

    /** 确认记录分页 */
    PageResult<TaConfirmDO> getConfirmPage(Long customerId, Long productId, int pageNo, int pageSize);

    /** 份额台账分页（期初→变动→期末逐笔） */
    PageResult<ShareLedgerEntryDO> getLedgerPage(PageParam pageParam, Integer bizType);

    /** 今日汇总（确认记录数/确认份额/确认金额） */
    Map<String, Object> getTodaySummary();

    /** 募集期基金成立统一按面值(1.0000)+认购期利息折算全部已缴款认购单并激活产品 */
    Map<String, Object> establishIpo(Long productId, java.time.LocalDate establishDate, String operator);

    /** 募集进度与最低成立门槛检查汇总 */
    Map<String, Object> getRaiseSummary(Long productId);

    /** 募集失败自动撤单解冻与已缴款本息全额退款（按单笔 REQUIRES_NEW 隔离，全部完成推进为 status=5） */
    Map<String, Object> failIpoAndRefund(Long productId, String reason, java.time.LocalDate refundDate, String operator);

    /** 产品清盘一阶段：置为清算中（status=2）冻结新交易并自动撤销待缴款/待确认 SUBMIT 订单 */
    Map<String, Object> initiateLiquidation(Long productId, java.time.LocalDate liquidateDate, String reason, String operator);

    /** 产品清盘二阶段试算预览（持有人数、总份额、预计返款总额与在途阻塞订单检查） */
    Map<String, Object> previewLiquidation(Long productId, BigDecimal liquidateNav);

    /** 产品清盘二阶段：全额份额归零结算并生成返款单，完成后置为已清盘（status=6，需 PRODUCT_LIQUIDATE 双人复核） */
    Map<String, Object> executeLiquidation(Long productId, java.time.LocalDate liquidateDate, BigDecimal liquidateNav,
                                           Long approvalRequestId, String makerUsername, String checkerUsername);

    /** 巨额赎回检测（统计指定产品在指定交易日的净赎回与比例） */
    Map<String, Object> checkHugeRedeem(Long productId, java.time.LocalDate tradeDate);

    /** 巨额赎回处置（按 DEFER-整单顺延 / PRORATA-按比例部分确认+余单顺延或撤销 / CANCEL-超额撤销） */
    com.sam.invest.ta.dal.dataobject.HugeRedeemDecisionDO processHugeRedeem(
            Long productId, java.time.LocalDate tradeDate, String policy, String operator);

    /** 查询巨额赎回历史决策记录 */
    PageResult<com.sam.invest.ta.dal.dataobject.HugeRedeemDecisionDO> getHugeRedeemPage(
            Long productId, int pageNo, int pageSize);

    /** 货币基金每日万份收益结转（按持仓比例派发收益份额，保持台账零差量） */
    Map<String, Object> settleMoneyFundYield(Long productId, java.time.LocalDate yieldDate,
                                             BigDecimal profit10k, BigDecimal annualized7d, String operator);

    /** 货币基金每日计提未付收益（挂入 holding.unpaid_yield，待月末或全额赎回自动结转） */
    Map<String, Object> accrueMoneyFundUnpaidYield(Long productId, java.time.LocalDate yieldDate,
                                                   BigDecimal profit10k, BigDecimal annualized7d, String operator);

    /** 货币基金月度自动结转未付收益（将 holding.unpaid_yield 转为可用份额并记台账） */
    Map<String, Object> carryForwardMoneyFundMonthly(Long productId, java.time.LocalDate carryDate, String operator);

    /** 日终货币基金收益自动调度（遍历活跃货基计提当日收益；若为当月最后交易日则自动月度结转） */
    Map<String, Object> runEodMoneyFundAccrual(java.time.LocalDate bizDate, String operator);

    /** 货币基金每日收益结转明细分页 */
    PageResult<com.sam.invest.ta.dal.dataobject.MoneyFundAccrualDO> getMoneyFundAccrualPage(
            Long productId, Long customerId, int pageNo, int pageSize);

    /** 错账红冲：对已确认有效记录执行红冲，原子回退/补回持仓与份额台账并生成红冲记录（保持日终0差异） */
    TaConfirmDO reverseConfirm(Long confirmId, String reason, boolean refundCash, String operator);

    /** 人工调账：针对指定客户×产品手工增减份额（如历史差错调账），同步写入份额台账与调账确认单 */
    TaConfirmDO manualAdjustLedger(Long customerId, Long productId, BigDecimal deltaShares,
                                   Long deltaAmountFen, BigDecimal nav, String reason, String operator);

    /** 产品管理费/托管费/销售服务费日计提（历史日优先读取 holding_daily_snapshot 时点份额，按产品+日期幂等） */
    Map<String, Object> accrueProductFees(java.time.LocalDate accrualDate, Long productId, String operator);

    /** 按月/季汇总未划付产品费用并生成划款清算单（ACCRUED -> PAYING，待出账核销后置为 SETTLED） */
    Map<String, Object> settleProductFees(Long productId, String periodType, String periodValue,
                                          java.time.LocalDate startDate, java.time.LocalDate endDate, String operator);

    /** 产品费用计提台账分页 */
    PageResult<com.sam.invest.ta.dal.dataobject.ProductFeeAccrualDO> getFeeAccrualPage(
            Long productId, java.time.LocalDate accrualDate, int pageNo, int pageSize);

    /** 正式净值更正试算预览 */
    Map<String, Object> previewNavCorrection(Long productId, java.time.LocalDate navDate, BigDecimal newNav);

    /** 执行正式净值更正与关联订单差额重算（必须经 NAV_CORRECTION 双人复核批准） */
    com.sam.invest.ta.dal.dataobject.ProductNavCorrectionDO executeNavCorrection(
            Long productId, java.time.LocalDate navDate, BigDecimal newNav, BigDecimal newAccNav,
            String reason, Long approvalRequestId, String makerUsername, String checkerUsername);

    /** 正式净值更正台账分页 */
    PageResult<com.sam.invest.ta.dal.dataobject.ProductNavCorrectionDO> getNavCorrectionPage(
            Long productId, int pageNo, int pageSize);
}
