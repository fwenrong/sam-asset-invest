package com.sam.invest.dashboard.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.dal.dataobject.CustomerFundAccountDO;
import com.sam.invest.customer.dal.dataobject.CustomerFundTxnDO;
import com.sam.invest.customer.dal.mysql.CustomerFundAccountMapper;
import com.sam.invest.customer.dal.mysql.CustomerFundTxnMapper;
import com.sam.invest.customer.dal.mysql.CustomerMapper;
import com.sam.invest.dashboard.dal.dataobject.AmlReportRecordDO;
import com.sam.invest.dashboard.dal.dataobject.FundAccountAnomalyDO;
import com.sam.invest.dashboard.dal.mysql.FundAccountAnomalyMapper;
import com.sam.invest.dashboard.service.manager.AmlComplianceManager;
import com.sam.invest.settlement.dal.dataobject.BankCardVerifyLogDO;
import com.sam.invest.settlement.dal.mysql.BankCardVerifyLogMapper;
import com.sam.invest.system.dal.dataobject.AlertRecordDO;
import com.sam.invest.system.dal.dataobject.FinLedgerBookDO;
import com.sam.invest.system.dal.mysql.FinLedgerBookMapper;
import com.sam.invest.system.service.AlertService;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.FinLedgerBookService;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.system.service.scope.DataScopeServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class FundAnomalyServiceImpl implements FundAnomalyService {

    private final FundAccountAnomalyMapper anomalyMapper;
    private final CustomerFundAccountMapper fundAccountMapper;
    private final CustomerFundTxnMapper fundTxnMapper;
    private final CustomerMapper customerMapper;
    private final BankCardVerifyLogMapper cardVerifyLogMapper;
    private final FinLedgerBookMapper bookMapper;
    private final DataScopeService dataScopeService;
    private final AlertService alertService;
    private final SerialService serialService;
    private final AmlComplianceManager amlComplianceManager;
    private final AmlReportService amlReportService;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Override
    public Map<String, Object> scanFundAccountAnomalies(String bookCode, LocalDate bizDate) {
        LocalDate targetDate = bizDate != null ? bizDate : LocalDate.now();
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        String reqBook = null;
        if (StringUtils.hasText(bookCode)) {
            dataScopeService.checkBook(bookCode);
            reqBook = bookCode.trim().toUpperCase();
        }

        List<FinLedgerBookDO> books = bookMapper.selectList(new LambdaQueryWrapper<FinLedgerBookDO>()
                .eq(FinLedgerBookDO::getStatus, 0));
        Map<String, FinLedgerBookDO> bookMap = books.stream()
                .collect(Collectors.toMap(FinLedgerBookDO::getBookCode, b -> b, (a, b) -> a));

        LambdaQueryWrapper<CustomerFundAccountDO> accQw = new LambdaQueryWrapper<CustomerFundAccountDO>()
                .eq(reqBook != null, CustomerFundAccountDO::getBookCode, reqBook)
                .orderByAsc(CustomerFundAccountDO::getId);
        if (reqBook == null && !scope.isAllOrg()) {
            if (scope.getAllowedBookCodes() != null && !scope.getAllowedBookCodes().isEmpty()) {
                accQw.in(CustomerFundAccountDO::getBookCode, scope.getAllowedBookCodes());
            } else {
                accQw.eq(CustomerFundAccountDO::getBookCode, scope.getBookCode());
            }
        }
        List<CustomerFundAccountDO> accounts = fundAccountMapper.selectList(accQw);
        if (accounts.isEmpty()) {
            return Map.of("bizDate", targetDate.toString(), "scannedAccounts", 0, "newAnomalies", 0);
        }

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime lookback48h = now.minusHours(48);
        List<CustomerFundTxnDO> recentAll = fundTxnMapper.selectList(
                new LambdaQueryWrapper<CustomerFundTxnDO>()
                        .eq(reqBook != null, CustomerFundTxnDO::getBookCode, reqBook)
                        .ge(CustomerFundTxnDO::getCreateTime, lookback48h)
                        .orderByAsc(CustomerFundTxnDO::getId));
        Map<Long, List<CustomerFundTxnDO>> recentByAcc = recentAll.stream()
                .collect(Collectors.groupingBy(CustomerFundTxnDO::getAccountId));

        List<BankCardVerifyLogDO> verifyFails = cardVerifyLogMapper.selectList(
                new LambdaQueryWrapper<BankCardVerifyLogDO>()
                        .eq(BankCardVerifyLogDO::getStatus, 2)
                        .ge(BankCardVerifyLogDO::getVerifyTime, now.minusHours(24)));
        Map<Long, List<BankCardVerifyLogDO>> verifyFailByAcc = verifyFails.stream()
                .collect(Collectors.groupingBy(BankCardVerifyLogDO::getFundAccountId));

        Map<Long, CustomerDO> custCache = new HashMap<>();
        int created = 0;
        List<String> createdNos = new ArrayList<>();

        for (CustomerFundAccountDO acc : accounts) {
            String effectiveBook = StringUtils.hasText(acc.getBookCode())
                    ? acc.getBookCode() : FinLedgerBookService.DEFAULT_BOOK_CODE;
            FinLedgerBookDO book = bookMap.get(effectiveBook);
            String effectiveOrg = book != null
                    ? DataScopeServiceImpl.normalizeOrg(book.getOrgCode()) : DataScopeInfo.DEFAULT_ORG;

            CustomerDO cust = custCache.computeIfAbsent(acc.getCustomerId(), customerMapper::selectById);
            String custName = cust != null ? cust.getName() : acc.getBankAccountName();
            boolean isInst = cust != null && Integer.valueOf(1).equals(cust.getType());

            long personThreshold = book != null && book.getAmlLargePersonFen() != null && book.getAmlLargePersonFen() > 0
                    ? book.getAmlLargePersonFen() : 50_000_000L;
            long instThreshold = book != null && book.getAmlLargeInstFen() != null && book.getAmlLargeInstFen() > 0
                    ? book.getAmlLargeInstFen() : 200_000_000L;
            long amlThreshold = isInst ? instThreshold : personThreshold;
            int splitHours = book != null && book.getAmlSplitWindowHours() != null && book.getAmlSplitWindowHours() > 0
                    ? book.getAmlSplitWindowHours() : 24;
            int dormantDays = book != null && book.getAmlDormantDays() != null && book.getAmlDormantDays() > 0
                    ? book.getAmlDormantDays() : 90;

            List<CustomerFundTxnDO> allRecent = recentByAcc.getOrDefault(acc.getId(), List.of());
            LocalDateTime windowCutoff = now.minusHours(splitHours);
            List<CustomerFundTxnDO> windowTxns = allRecent.stream()
                    .filter(t -> t.getCreateTime() == null || !t.getCreateTime().isBefore(windowCutoff))
                    .toList();

            // 1. FAST_IN_OUT: 短时大额充入后高比例快速提现且无实际基金投资
            long rechargeSum = sumByTypes(windowTxns, Set.of("RECHARGE"));
            long withdrawSum = sumByTypes(windowTxns, Set.of("WITHDRAW"));
            long investSum = sumByTypes(windowTxns, Set.of("PURCHASE_DEDUCT", "PURCHASE_FREEZE"));
            long fastFloor = Math.max(500_000L, Math.min(5_000_000L, amlThreshold / 10));
            if (rechargeSum >= fastFloor && withdrawSum * 100L >= rechargeSum * 80L && investSum * 100L < rechargeSum * 15L) {
                String summary = String.format("账户 %s 在 %d 小时内充值 %s 元后快速提现 %s 元（提现占比 >=80%%，申购投入仅 %s 元），疑似资金空转/快进快出",
                        acc.getAccountNo(), splitHours, MoneyUtil.toYuanPlain(rechargeSum),
                        MoneyUtil.toYuanPlain(withdrawSum), MoneyUtil.toYuanPlain(investSum));
                String res = recordAndAlert(acc, effectiveBook, effectiveOrg, custName, "FAST_IN_OUT", "CRITICAL",
                        "FUND_FAST_IN_OUT", targetDate, rechargeSum + withdrawSum, windowTxns.size(), splitHours,
                        summary, Map.of("rechargeFen", rechargeSum, "withdrawFen", withdrawSum, "investFen", investSum));
                if (res != null) {
                    created++;
                    createdNos.add(res);
                }
            }

            // 2. STRUCTURED_SPLIT: 多笔单笔低于标准但累计逼近或超过大额报送门槛（>= 80%）
            List<CustomerFundTxnDO> splitCandidates = windowTxns.stream()
                    .filter(t -> Set.of("RECHARGE", "WITHDRAW", "PURCHASE_DEDUCT").contains(t.getBizType()))
                    .filter(t -> {
                        long amt = Math.abs(t.getAmount() == null ? 0L : t.getAmount());
                        return amt >= Math.max(100_000L, amlThreshold / 10) && amt < amlThreshold;
                    })
                    .toList();
            long splitSum = splitCandidates.stream().mapToLong(t -> Math.abs(t.getAmount())).sum();
            if (splitCandidates.size() >= 3 && splitSum * 100L >= amlThreshold * 80L) {
                String summary = String.format("账户 %s 在 %d 小时内发生 %d 笔中额拆单交易，累计 %s 元（单笔均低于 %s 元标准），疑似拆分规避大额监测",
                        acc.getAccountNo(), splitHours, splitCandidates.size(),
                        MoneyUtil.toYuanPlain(splitSum), MoneyUtil.toYuanPlain(amlThreshold));
                String res = recordAndAlert(acc, effectiveBook, effectiveOrg, custName, "STRUCTURED_SPLIT", "CRITICAL",
                        "FUND_SPLIT_TXN", targetDate, splitSum, splitCandidates.size(), splitHours,
                        summary, Map.of("splitCount", splitCandidates.size(), "splitSumFen", splitSum, "thresholdFen", amlThreshold));
                if (res != null) {
                    created++;
                    createdNos.add(res);
                }
            }

            // 3. DORMANT_REACTIVATED: 长期静默户（>= dormantDays 天无流水）突发大额动账
            long dormantFloor = Math.max(1_000_000L, amlThreshold / 5);
            long day24Flow = allRecent.stream()
                    .filter(t -> t.getCreateTime() != null && !t.getCreateTime().isBefore(now.minusHours(24)))
                    .mapToLong(t -> Math.abs(t.getAmount() == null ? 0L : t.getAmount()))
                    .sum();
            if (day24Flow >= dormantFloor) {
                LocalDateTime dormantWindowStart = now.minusDays(dormantDays);
                LocalDateTime before24h = now.minusHours(24);
                boolean oldAccount = acc.getCreateTime() != null && acc.getCreateTime().isBefore(dormantWindowStart);
                if (oldAccount) {
                    Long priorCnt = fundTxnMapper.selectCount(new LambdaQueryWrapper<CustomerFundTxnDO>()
                            .eq(CustomerFundTxnDO::getAccountId, acc.getId())
                            .ge(CustomerFundTxnDO::getCreateTime, dormantWindowStart)
                            .lt(CustomerFundTxnDO::getCreateTime, before24h));
                    if (priorCnt != null && priorCnt == 0L) {
                        String summary = String.format("长期睡眠账户 %s（静默超 %d 天）24 小时内突发资金流动 %s 元",
                                acc.getAccountNo(), dormantDays, MoneyUtil.toYuanPlain(day24Flow));
                        String res = recordAndAlert(acc, effectiveBook, effectiveOrg, custName, "DORMANT_REACTIVATED", "WARN",
                                "FUND_DORMANT_WAKE", targetDate, day24Flow, allRecent.size(), 24,
                                summary, Map.of("dormantDays", dormantDays, "wakeFlowFen", day24Flow));
                        if (res != null) {
                            created++;
                            createdNos.add(res);
                        }
                    }
                }
            }

            // 4. FREQ_VERIFY_FAIL: 24小时内银行卡四要素认证失败 >= 3 次
            List<BankCardVerifyLogDO> fails = verifyFailByAcc.getOrDefault(acc.getId(), List.of());
            if (fails.size() >= 3) {
                String summary = String.format("资金账户 %s 24 小时内银行卡四要素实名认证连续失败 %d 次，疑似盗卡试探或身份冒用",
                        acc.getAccountNo(), fails.size());
                String res = recordAndAlert(acc, effectiveBook, effectiveOrg, custName, "FREQ_VERIFY_FAIL", "WARN",
                        "FUND_VERIFY_ABUSE", targetDate, 0L, fails.size(), 24,
                        summary, Map.of("failCount", fails.size(), "verifyNos",
                                fails.stream().map(BankCardVerifyLogDO::getVerifyNo).toList()));
                if (res != null) {
                    created++;
                    createdNos.add(res);
                }
            }

            // 5. OVERFREEZE_OR_SPIKE: 余额/冻结不变量异常
            long bal = acc.getBalance() == null ? 0L : acc.getBalance();
            long frozen = acc.getFrozenBalance() == null ? 0L : acc.getFrozenBalance();
            if (bal < 0 || frozen < 0 || frozen > bal) {
                String summary = String.format("资金账户 %s 账务状态异常：余额=%s 元，冻结=%s 元，存在超额冻结或负数透支风险",
                        acc.getAccountNo(), MoneyUtil.toYuanPlain(bal), MoneyUtil.toYuanPlain(frozen));
                String res = recordAndAlert(acc, effectiveBook, effectiveOrg, custName, "OVERFREEZE_OR_SPIKE", "CRITICAL",
                        "FUND_FAST_IN_OUT", targetDate, Math.max(Math.abs(bal), frozen), 1, 24,
                        summary, Map.of("balanceFen", bal, "frozenFen", frozen));
                if (res != null) {
                    created++;
                    createdNos.add(res);
                }
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bizDate", targetDate.toString());
        out.put("scannedAccounts", accounts.size());
        out.put("newAnomalies", created);
        out.put("createdAnomalyNos", createdNos);
        return out;
    }

    @Override
    public PageResult<FundAccountAnomalyDO> getAnomalyPage(String bookCode, String anomalyType,
                                                           String status, String severity,
                                                           int pageNo, int pageSize) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        String reqBook = null;
        if (StringUtils.hasText(bookCode)) {
            dataScopeService.checkBook(bookCode);
            reqBook = bookCode.trim().toUpperCase();
        }
        LambdaQueryWrapper<FundAccountAnomalyDO> qw = new LambdaQueryWrapper<FundAccountAnomalyDO>()
                .eq(reqBook != null, FundAccountAnomalyDO::getBookCode, reqBook);
        if (reqBook == null && !scope.isAllOrg()) {
            if (scope.getAllowedBookCodes() != null && !scope.getAllowedBookCodes().isEmpty()) {
                qw.in(FundAccountAnomalyDO::getBookCode, scope.getAllowedBookCodes());
            } else {
                qw.eq(FundAccountAnomalyDO::getBookCode, scope.getBookCode());
            }
        }
        qw.eq(StringUtils.hasText(anomalyType), FundAccountAnomalyDO::getAnomalyType, anomalyType)
                .eq(StringUtils.hasText(status), FundAccountAnomalyDO::getStatus, status)
                .eq(StringUtils.hasText(severity), FundAccountAnomalyDO::getSeverity, severity)
                .orderByDesc(FundAccountAnomalyDO::getId);
        Page<FundAccountAnomalyDO> page = anomalyMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    public FundAccountAnomalyDO handleAnomaly(Long id, String targetStatus, String handleRemark,
                                              boolean escalateToAml, String operator) {
        FundAccountAnomalyDO existing = anomalyMapper.selectById(id);
        if (existing == null) {
            throw new ServiceException(1_010_001_001, "资金账户异常记录不存在");
        }
        dataScopeService.checkBook(existing.getBookCode());
        dataScopeService.checkOrgAndOwner(existing.getOrgCode(), null);

        String normTarget = StringUtils.hasText(targetStatus) ? targetStatus.trim().toUpperCase() : "INVESTIGATING";
        if (!Set.of("INVESTIGATING", "CONFIRMED_SUSPICIOUS", "DISMISSED").contains(normTarget)) {
            throw new ServiceException(1_010_001_003, "仅支持流转为 INVESTIGATING / CONFIRMED_SUSPICIOUS / DISMISSED");
        }
        String amlReportNo = existing.getRelatedAmlReportNo();
        if ((escalateToAml || Objects.equals("CONFIRMED_SUSPICIOUS", normTarget)) && !StringUtils.hasText(amlReportNo)) {
            AmlReportRecordDO str = amlReportService.createFromAnomaly(existing, operator);
            if (str != null) {
                amlReportNo = str.getReportNo();
            }
        }
        return amlComplianceManager.updateAnomalyStatusAtomically(
                id, List.of("OPEN", "INVESTIGATING"), normTarget, amlReportNo, operator,
                StringUtils.hasText(handleRemark) ? handleRemark.trim() : normTarget);
    }

    private String recordAndAlert(CustomerFundAccountDO acc, String bookCode, String orgCode, String custName,
                                  String anomalyType, String severity, String alertRuleCode, LocalDate bizDate,
                                  long triggerAmountFen, int txnCount, int windowHours,
                                  String summary, Map<String, Object> evidence) {
        String key = serialService.dateKey("FA");
        String anomalyNo = key + serialService.nextFormatted(key, 8);
        String dedupKey = bookCode + ":" + acc.getId() + ":" + anomalyType + ":" + bizDate;

        FundAccountAnomalyDO rec = new FundAccountAnomalyDO();
        rec.setAnomalyNo(anomalyNo);
        rec.setDedupKey(dedupKey);
        rec.setBookCode(bookCode);
        rec.setOrgCode(orgCode);
        rec.setCustomerId(acc.getCustomerId());
        rec.setCustomerName(custName != null ? custName : "");
        rec.setFundAccountId(acc.getId());
        rec.setAccountNo(acc.getAccountNo());
        rec.setAnomalyType(anomalyType);
        rec.setSeverity(severity);
        rec.setTriggerAmountFen(triggerAmountFen);
        rec.setTxnCount(txnCount);
        rec.setWindowHours(windowHours);
        rec.setSummary(summary);
        try {
            rec.setEvidenceJson(jsonMapper.writeValueAsString(evidence));
        } catch (Exception ex) {
            rec.setEvidenceJson("{}");
        }
        rec.setStatus("OPEN");

        FundAccountAnomalyDO inserted = amlComplianceManager.insertAnomalyIfAbsent(rec);
        if (inserted == null) {
            return null;
        }
        AlertRecordDO alert = alertService.triggerAlert(
                alertRuleCode,
                "ANO:" + dedupKey,
                orgCode,
                "[" + bookCode + "] 资金账户异常：" + anomalyType + "（" + acc.getAccountNo() + "）",
                summary,
                rec.getEvidenceJson());
        if (alert != null) {
            amlComplianceManager.bindAlertNo(inserted.getId(), alert.getAlertNo());
        }
        return inserted.getAnomalyNo();
    }

    private long sumByTypes(List<CustomerFundTxnDO> list, Set<String> types) {
        long sum = 0L;
        for (CustomerFundTxnDO t : list) {
            if (types.contains(t.getBizType()) && t.getAmount() != null) {
                sum += Math.abs(t.getAmount());
            }
        }
        return sum;
    }
}
