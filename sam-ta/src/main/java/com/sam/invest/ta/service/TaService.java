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
     * 申购 PAID → CONFIRMED（确认份额、费用，按产品最新净值）；
     * 赎回 SUBMIT → CONFIRMED（扣减份额、写台账分录、生成返款单）。
     */
    TaConfirmDO confirmOrder(Long orderId, String operator);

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
}
