package com.sam.invest.ta.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.lock.DistributedLock;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.holding.service.HoldingService;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.nav.NavSyncService;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.settlement.service.BankReconcileService;
import com.sam.invest.settlement.service.gateway.BankGatewayService;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.ta.dal.dataobject.EodBatchLogDO;
import com.sam.invest.ta.dal.mysql.EodBatchLogMapper;
import com.sam.invest.ta.service.manager.EodBatchManager;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.service.AipPlanService;
import com.sam.invest.trade.service.TradeOrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 日终批处理定时调度链路实现：单单/单步隔离、可定时抢锁或人工重跑、全量记录执行摘要。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EodBatchServiceImpl implements EodBatchService {

    private static final int DEFAULT_UNPAID_TIMEOUT_HOURS = 24;
    private static final int CANCEL_SCAN_LIMIT = 500;

    private final NavSyncService navSyncService;
    private final ProductService productService;
    private final TradeOrderService tradeOrderService;
    private final AipPlanService aipPlanService;
    private final TaService taService;
    private final HoldingService holdingService;
    private final BankReconcileService bankReconcileService;
    private final ObjectProvider<BankGatewayService> bankGatewayServiceProvider;
    private final TradeCalendarService tradeCalendarService;
    private final ObjectProvider<OfdSftpService> ofdSftpServiceProvider;
    private final EodBatchLogMapper batchLogMapper;
    private final SerialService serialService;
    private final EodBatchManager eodBatchManager;

    @Override
    public EodBatchLogDO runStep(String stepCode, LocalDate bizDate, Integer unpaidTimeoutHours,
                                 String triggerType, String operator) {
        if (!StringUtils.hasText(stepCode)) {
            throw new ServiceException(400, "请指定批处理步骤编码");
        }
        String code = stepCode.trim().toUpperCase();
        LocalDate targetDate = bizDate != null ? bizDate : tradeCalendarService.resolveApplyDate();
        String trig = StringUtils.hasText(triggerType) ? triggerType : "MANUAL";
        String op = StringUtils.hasText(operator) ? operator : "system";

        long startMs = System.currentTimeMillis();
        int processed = 0;
        int success = 0;
        int failed = 0;
        String status = "SUCCESS";
        String summary;

        try {
            switch (code) {
                case STEP_NAV_SYNC -> {
                    Map<String, Object> r = navSyncService.sync(null);
                    int synced = toInt(r.get("synced"));
                    int skipped = toInt(r.get("skipped"));
                    failed = toInt(r.get("failed"));
                    processed = synced + skipped + failed;
                    success = synced + skipped;
                    status = failed > 0 ? "PARTIAL" : "SUCCESS";
                    summary = "数据源=" + r.get("source") + "，新增净值=" + synced + "，跳过=" + skipped + "，失败=" + failed;
                }
                case STEP_AUTO_CANCEL_UNPAID -> {
                    int hours = unpaidTimeoutHours != null ? unpaidTimeoutHours : DEFAULT_UNPAID_TIMEOUT_HOURS;
                    LocalDateTime cutoff = hours <= 0 ? LocalDateTime.now().plusMinutes(1)
                            : LocalDateTime.now().minusHours(hours);
                    List<TradeOrderDO> unpaidList = tradeOrderService.findTimeoutUnpaidOrders(cutoff, CANCEL_SCAN_LIMIT);
                    processed = unpaidList.size();
                    for (TradeOrderDO ord : unpaidList) {
                        try {
                            eodBatchManager.cancelUnpaidOrderNewTx(ord.getId(), hours);
                            success++;
                        } catch (Exception ex) {
                            failed++;
                            log.warn("[eodAutoCancel] orderId={} failed: {}", ord.getId(), ex.getMessage());
                        }
                    }
                    status = failed > 0 ? (success > 0 ? "PARTIAL" : "FAILED") : "SUCCESS";
                    summary = "扫描超时未缴款申购单=" + processed + "，自动撤单解冻=" + success + "，失败=" + failed;
                }
                case STEP_RAISE_SETTLE -> {
                    List<ProductDO> raising = productService.listRaisingProducts();
                    int established = 0;
                    int raiseFailed = 0;
                    for (ProductDO prod : raising) {
                        if (prod.getRaiseEndDate() == null || !prod.getRaiseEndDate().isBefore(targetDate)) {
                            continue;
                        }
                        processed++;
                        try {
                            Map<String, Object> raiseSum = taService.getRaiseSummary(prod.getId());
                            if (Boolean.TRUE.equals(raiseSum.get("eligible"))) {
                                taService.establishIpo(prod.getId(), targetDate, op);
                                established++;
                            } else {
                                taService.failIpoAndRefund(prod.getId(),
                                        "募集期截止(" + prod.getRaiseEndDate() + ")未达成立门槛："
                                                + raiseSum.get("shortfallReason"),
                                        targetDate, op);
                                raiseFailed++;
                            }
                            success++;
                        } catch (Exception ex) {
                            failed++;
                            log.warn("[eodRaiseSettle] productId={} failed: {}", prod.getId(), ex.getMessage());
                        }
                    }
                    status = failed > 0 ? (success > 0 ? "PARTIAL" : "FAILED") : "SUCCESS";
                    summary = "到期募集产品=" + processed + "，达标成立=" + established
                            + "，未达标自动退款=" + raiseFailed + "，失败=" + failed;
                }
                case STEP_AUTO_CONFIRM -> {
                    Map<String, Integer> aipRes = aipPlanService.runDuePlans();
                    Map<String, Integer> taRes = taService.batchConfirm(op);
                    int aipOk = toInt(aipRes.get("success"));
                    int aipFail = toInt(aipRes.get("failed"));
                    int taOk = toInt(taRes.get("confirmedPurchase")) + toInt(taRes.get("confirmedRedeem"))
                            + toInt(taRes.get("confirmedSwitch")) + toInt(taRes.get("registeredRecovered"));
                    int taFail = toInt(taRes.get("failed"));
                    success = aipOk + taOk;
                    failed = aipFail + taFail;
                    processed = success + failed;
                    status = failed > 0 ? (success > 0 ? "PARTIAL" : "FAILED") : "SUCCESS";
                    summary = "定投执行=" + aipOk + "(失败" + aipFail + ")，TA确认申购="
                            + toInt(taRes.get("confirmedPurchase")) + " 赎回=" + toInt(taRes.get("confirmedRedeem"))
                            + " 转换=" + toInt(taRes.get("confirmedSwitch")) + " 恢复="
                            + toInt(taRes.get("registeredRecovered")) + " 失败=" + taFail;
                }
                case STEP_MONEY_FUND_YIELD -> {
                    Map<String, Object> mfRes = taService.runEodMoneyFundAccrual(targetDate, op);
                    success = toInt(mfRes.get("holdersAccrued")) + toInt(mfRes.get("monthlyCarriedHolders"));
                    processed = success;
                    summary = "货基日=" + mfRes.get("bizDate") + "，处理产品=" + mfRes.get("productsProcessed")
                            + "，日计提未付户=" + mfRes.get("holdersAccrued")
                            + "，月末结转=" + mfRes.get("monthEndCarryTriggered")
                            + "(结转户=" + mfRes.get("monthlyCarriedHolders") + ")";
                }
                case STEP_HOLDING_SNAPSHOT -> {
                    Map<String, Object> snapRes = holdingService.generateDailySnapshots(targetDate, op);
                    int rows = toInt(snapRes.get("rowCount"));
                    processed = rows;
                    success = rows;
                    summary = "快照日=" + snapRes.get("snapshotDate") + "，生成持仓快照=" + rows
                            + "，总市值(分)=" + snapRes.get("totalMarketValueFen")
                            + "，浮动盈亏(分)=" + snapRes.get("totalUnrealizedProfitFen");
                }
                case STEP_FEE_ACCRUAL -> {
                    Map<String, Object> feeRes = taService.accrueProductFees(targetDate, null, op);
                    success = toInt(feeRes.get("accruedCount"));
                    int skipped = toInt(feeRes.get("skippedCount"));
                    processed = success + skipped;
                    summary = "计提日=" + feeRes.get("accrualDate") + "，新增计提产品=" + success
                            + "，跳过=" + skipped + "，管理费(分)=" + feeRes.get("totalMgmtFeeFen")
                            + "，托管费(分)=" + feeRes.get("totalCustodianFeeFen");
                }
                case STEP_AUTO_RECONCILE -> {
                    BankGatewayService gwSvc = bankGatewayServiceProvider.getIfAvailable();
                    int gwSettled = 0;
                    int gwFailed = 0;
                    long gwOpen = 0;
                    if (gwSvc != null) {
                        Map<String, Object> pollRes = gwSvc.pollProcessingTransactions(null, 50);
                        gwSettled = toInt(pollRes.get("settledSuccess")) + toInt(pollRes.get("settledBounced"));
                        gwFailed = toInt(pollRes.get("failed"));
                        gwOpen = gwSvc.countUnsettledThrough(targetDate);
                    }
                    List<Map<String, Object>> ledgerDiffs = taService.dailyCheck();
                    Map<String, Object> bankRes = bankReconcileService.runAutoReconcile(targetDate, op);
                    int diffCnt = ledgerDiffs.size();
                    int openBank = toInt(bankRes.get("openDiscrepancies"));
                    int carriedBank = toInt(bankRes.get("carriedDiscrepancies"));
                    int fundDiffs = toInt(bankRes.get("fundLedgerDifferences"));
                    success = toInt(bankRes.get("newlyMatched")) + gwSettled;
                    failed = diffCnt + fundDiffs + openBank + carriedBank + gwFailed;
                    processed = success + failed;
                    status = failed > 0 || gwOpen > 0 || toInt(bankRes.get("processingBills")) > 0 ? "PARTIAL" : "SUCCESS";
                    summary = "TA台账持仓差异=" + diffCnt + "，网关查证终态=" + gwSettled
                            + "，客户资金台账差异=" + fundDiffs
                            + "，网关查证失败=" + gwFailed + "，网关在途=" + gwOpen
                            + "，银行新勾兑=" + toInt(bankRes.get("newlyMatched"))
                            + "，自动完成单据=" + toInt(bankRes.get("autoConfirmed"))
                            + "，未平账银行差异=" + openBank + "，前期未平账差异=" + carriedBank
                            + "，在途清算单=" + toInt(bankRes.get("processingBills"));
                }
                case STEP_OFD_SFTP_PUSH -> {
                    OfdSftpService sftp = ofdSftpServiceProvider.getIfAvailable();
                    if (sftp == null) {
                        throw new ServiceException(500, "OFD SFTP 服务未就绪");
                    }
                    Map<String, Object> pushRes = sftp.pushDailyBatch(targetDate, true, true, true, null, op);
                    @SuppressWarnings("unchecked")
                    List<?> files = (List<?>) pushRes.getOrDefault("uploadedFiles", List.of());
                    processed = files.size();
                    success = files.size();
                    summary = "SFTP/前置机推送(" + pushRes.get("channelMode") + ")，上传文件=" + files.size()
                            + "，索引=" + pushRes.get("indexFileName");
                }
                case STEP_OFD_SFTP_PULL -> {
                    OfdSftpService sftp = ofdSftpServiceProvider.getIfAvailable();
                    if (sftp == null) {
                        throw new ServiceException(500, "OFD SFTP 服务未就绪");
                    }
                    Map<String, Object> pullRes = sftp.pullAndProcess(op);
                    success = toInt(pullRes.get("processedCount"));
                    failed = toInt(pullRes.get("failedCount"));
                    processed = success + failed;
                    status = failed > 0 ? (success > 0 ? "PARTIAL" : "FAILED") : "SUCCESS";
                    summary = "SFTP/前置机拉取(" + pullRes.get("channelMode") + ")，成功=" + success
                            + "，失败=" + failed + "，归档=" + toInt(pullRes.get("archivedCount"));
                }
                default -> throw new ServiceException(400, "未知日终步骤：" + code);
            }
        } catch (Exception ex) {
            status = "FAILED";
            failed++;
            summary = "执行失败：" + ex.getMessage();
            log.error("[runStep] step={} failed", code, ex);
        }

        long costMs = System.currentTimeMillis() - startMs;
        return insertLog(targetDate, code, trig, status, processed, success, failed, summary, costMs, op);
    }

    @Override
    @DistributedLock(prefix = "sam:lock:eod:", key = "'full'", waitMs = 3000L, leaseMs = 120_000L,
            message = "日终批处理全链路正在执行中，请勿重复启动")
    public Map<String, Object> runFullEod(LocalDate bizDate, Integer unpaidTimeoutHours,
                                          String triggerType, String operator) {
        LocalDate targetDate = bizDate != null ? bizDate : tradeCalendarService.resolveApplyDate();
        String trig = StringUtils.hasText(triggerType) ? triggerType : "MANUAL";
        String op = StringUtils.hasText(operator) ? operator : "system";
        long startMs = System.currentTimeMillis();

        List<EodBatchLogDO> steps = new ArrayList<>();
        steps.add(runStep(STEP_NAV_SYNC, targetDate, unpaidTimeoutHours, trig, op));
        steps.add(runStep(STEP_AUTO_CANCEL_UNPAID, targetDate, unpaidTimeoutHours, trig, op));
        steps.add(runStep(STEP_RAISE_SETTLE, targetDate, unpaidTimeoutHours, trig, op));
        steps.add(runStep(STEP_AUTO_CONFIRM, targetDate, unpaidTimeoutHours, trig, op));
        steps.add(runStep(STEP_HOLDING_SNAPSHOT, targetDate, unpaidTimeoutHours, trig, op));
        steps.add(runStep(STEP_FEE_ACCRUAL, targetDate, unpaidTimeoutHours, trig, op));
        steps.add(runStep(STEP_AUTO_RECONCILE, targetDate, unpaidTimeoutHours, trig, op));

        int totalOk = steps.stream().mapToInt(s -> s.getSuccessCount() == null ? 0 : s.getSuccessCount()).sum();
        int totalFail = steps.stream().mapToInt(s -> s.getFailedCount() == null ? 0 : s.getFailedCount()).sum();
        boolean anyFailed = steps.stream().anyMatch(s -> "FAILED".equals(s.getStatus()));
        boolean anyPartial = steps.stream().anyMatch(s -> "PARTIAL".equals(s.getStatus()));
        String overallStatus = anyFailed ? "PARTIAL" : (anyPartial ? "PARTIAL" : "SUCCESS");

        long costMs = System.currentTimeMillis() - startMs;
        EodBatchLogDO overall = insertLog(targetDate, STEP_FULL_EOD, trig, overallStatus,
                totalOk + totalFail, totalOk, totalFail,
                "日终全链路 7 步执行完毕，状态=" + overallStatus, costMs, op);

        Map<String, Object> res = new HashMap<>();
        res.put("overall", overall);
        res.put("steps", steps);
        return res;
    }

    @Override
    public PageResult<EodBatchLogDO> getLogPage(LocalDate bizDate, String stepCode, int pageNo, int pageSize) {
        Page<EodBatchLogDO> page = batchLogMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<EodBatchLogDO>()
                        .eq(bizDate != null, EodBatchLogDO::getBizDate, bizDate)
                        .eq(StringUtils.hasText(stepCode), EodBatchLogDO::getStepCode, stepCode)
                        .orderByDesc(EodBatchLogDO::getId));
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    private EodBatchLogDO insertLog(LocalDate bizDate, String stepCode, String triggerType, String status,
                                    int processed, int success, int failed, String summary, long costMs, String op) {
        String key = serialService.dateKey("EO");
        EodBatchLogDO logDO = new EodBatchLogDO();
        logDO.setBatchNo(key + serialService.nextFormatted(key, 8));
        logDO.setBizDate(bizDate);
        logDO.setStepCode(stepCode);
        logDO.setTriggerType(triggerType);
        logDO.setStatus(status);
        logDO.setProcessedCount(processed);
        logDO.setSuccessCount(success);
        logDO.setFailedCount(failed);
        logDO.setSummary(summary != null && summary.length() > 490 ? summary.substring(0, 490) : summary);
        logDO.setCostMs(costMs);
        logDO.setOperator(op);
        logDO.setCreator(op);
        logDO.setUpdater(op);
        return eodBatchManager.insertLogAtomically(logDO);
    }

    private static int toInt(Object val) {
        if (val instanceof Number n) {
            return n.intValue();
        }
        return 0;
    }
}
