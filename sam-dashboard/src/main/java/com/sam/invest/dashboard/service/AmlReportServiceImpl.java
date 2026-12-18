package com.sam.invest.dashboard.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.common.util.CryptoHashUtil;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.dal.dataobject.CustomerFundAccountDO;
import com.sam.invest.customer.dal.dataobject.CustomerFundTxnDO;
import com.sam.invest.customer.dal.mysql.CustomerFundAccountMapper;
import com.sam.invest.customer.dal.mysql.CustomerFundTxnMapper;
import com.sam.invest.customer.dal.mysql.CustomerMapper;
import com.sam.invest.dashboard.dal.dataobject.AmlReportRecordDO;
import com.sam.invest.dashboard.dal.dataobject.FundAccountAnomalyDO;
import com.sam.invest.dashboard.dal.mysql.AmlReportRecordMapper;
import com.sam.invest.dashboard.dal.mysql.FundAccountAnomalyMapper;
import com.sam.invest.dashboard.service.manager.AmlComplianceManager;
import com.sam.invest.system.dal.dataobject.FinLedgerBookDO;
import com.sam.invest.system.dal.mysql.FinLedgerBookMapper;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.FinLedgerBookService;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.system.service.scope.DataScopeServiceImpl;
import com.sam.invest.trade.dal.dataobject.TradeRiskEvidenceDO;
import com.sam.invest.trade.dal.mysql.TradeRiskEvidenceMapper;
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
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AmlReportServiceImpl implements AmlReportService {

    private static final long DEFAULT_PERSON_THRESHOLD_FEN = 50_000_000L;
    private static final long DEFAULT_INST_THRESHOLD_FEN = 200_000_000L;
    private static final Set<String> LVTR_BIZ_TYPES = Set.of(
            "RECHARGE", "WITHDRAW", "PURCHASE_DEDUCT", "REDEEM_INFLOW", "DIVIDEND_INFLOW");

    private final AmlReportRecordMapper amlReportMapper;
    private final FundAccountAnomalyMapper anomalyMapper;
    private final CustomerMapper customerMapper;
    private final CustomerFundAccountMapper fundAccountMapper;
    private final CustomerFundTxnMapper fundTxnMapper;
    private final TradeRiskEvidenceMapper riskEvidenceMapper;
    private final FinLedgerBookMapper bookMapper;
    private final FinLedgerBookService ledgerBookService;
    private final DataScopeService dataScopeService;
    private final SerialService serialService;
    private final AmlComplianceManager amlComplianceManager;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Override
    public PageResult<AmlReportRecordDO> getReportPage(String bookCode, String reportType, String status,
                                                       LocalDate beginDate, LocalDate endDate,
                                                       int pageNo, int pageSize) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        String reqBook = null;
        if (StringUtils.hasText(bookCode)) {
            dataScopeService.checkBook(bookCode);
            reqBook = bookCode.trim().toUpperCase();
        }
        LambdaQueryWrapper<AmlReportRecordDO> qw = new LambdaQueryWrapper<AmlReportRecordDO>()
                .eq(reqBook != null, AmlReportRecordDO::getBookCode, reqBook);
        if (reqBook == null && !scope.isAllOrg()) {
            if (scope.getAllowedBookCodes() != null && !scope.getAllowedBookCodes().isEmpty()) {
                qw.in(AmlReportRecordDO::getBookCode, scope.getAllowedBookCodes());
            } else {
                qw.eq(AmlReportRecordDO::getBookCode, scope.getBookCode());
            }
        }
        qw.eq(StringUtils.hasText(reportType), AmlReportRecordDO::getReportType, reportType)
                .eq(StringUtils.hasText(status), AmlReportRecordDO::getStatus, status)
                .ge(beginDate != null, AmlReportRecordDO::getReportDate, beginDate)
                .le(endDate != null, AmlReportRecordDO::getReportDate, endDate)
                .orderByDesc(AmlReportRecordDO::getId);
        Page<AmlReportRecordDO> page = amlReportMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    public AmlReportRecordDO getValidReport(Long id) {
        AmlReportRecordDO r = amlReportMapper.selectById(id);
        if (r == null) {
            throw new ServiceException(1_010_002_001, "反洗钱监管报送记录不存在");
        }
        dataScopeService.checkBook(r.getBookCode());
        dataScopeService.checkOrgAndOwner(r.getOrgCode(), null);
        return r;
    }

    @Override
    public Map<String, Object> screenDailyAml(LocalDate reportDate, String bookCode,
                                              Long overridePersonThresholdFen,
                                              Long overrideInstThresholdFen,
                                              String operator) {
        LocalDate targetDate = reportDate != null ? reportDate : LocalDate.now();
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();

        List<FinLedgerBookDO> books;
        if (StringUtils.hasText(bookCode)) {
            dataScopeService.checkBook(bookCode);
            FinLedgerBookDO b = ledgerBookService.getByBookCode(bookCode.trim().toUpperCase());
            if (b == null) {
                throw new ServiceException(1_002_005_010, "财务账套不存在: " + bookCode);
            }
            books = List.of(b);
        } else {
            books = bookMapper.selectList(new LambdaQueryWrapper<FinLedgerBookDO>()
                    .eq(FinLedgerBookDO::getStatus, 0)
                    .orderByAsc(FinLedgerBookDO::getId));
            if (!scope.isAllOrg()) {
                books = books.stream().filter(b -> scope.isBookAllowed(b.getBookCode())).toList();
            }
        }

        LocalDateTime start = targetDate.atStartOfDay();
        LocalDateTime end = targetDate.plusDays(1).atStartOfDay();
        int largeValueCount = 0;
        int suspiciousCount = 0;
        List<String> createdNos = new ArrayList<>();

        for (FinLedgerBookDO book : books) {
            long personLimit = overridePersonThresholdFen != null && overridePersonThresholdFen > 0
                    ? overridePersonThresholdFen
                    : (book.getAmlLargePersonFen() != null && book.getAmlLargePersonFen() > 0
                    ? book.getAmlLargePersonFen() : DEFAULT_PERSON_THRESHOLD_FEN);
            long instLimit = overrideInstThresholdFen != null && overrideInstThresholdFen > 0
                    ? overrideInstThresholdFen
                    : (book.getAmlLargeInstFen() != null && book.getAmlLargeInstFen() > 0
                    ? book.getAmlLargeInstFen() : DEFAULT_INST_THRESHOLD_FEN);

            // 1) 大额交易（LVTR）：按账套 + 客户当日资金流水累计金额对比人行 0502/0503 标准
            List<CustomerFundTxnDO> dayTxns = fundTxnMapper.selectList(
                    new LambdaQueryWrapper<CustomerFundTxnDO>()
                            .eq(CustomerFundTxnDO::getBookCode, book.getBookCode())
                            .in(CustomerFundTxnDO::getBizType, LVTR_BIZ_TYPES)
                            .ge(CustomerFundTxnDO::getCreateTime, start)
                            .lt(CustomerFundTxnDO::getCreateTime, end));
            Map<Long, List<CustomerFundTxnDO>> byCustomer = dayTxns.stream()
                    .collect(Collectors.groupingBy(CustomerFundTxnDO::getCustomerId));

            Map<Long, CustomerDO> custCache = new HashMap<>();
            Map<Long, CustomerFundAccountDO> accCache = new HashMap<>();
            for (Map.Entry<Long, List<CustomerFundTxnDO>> entry : byCustomer.entrySet()) {
                Long cid = entry.getKey();
                List<CustomerFundTxnDO> list = entry.getValue();
                long totalFen = list.stream().mapToLong(t -> t.getAmount() == null ? 0L : Math.abs(t.getAmount())).sum();
                CustomerDO cust = custCache.computeIfAbsent(cid, customerMapper::selectById);
                if (cust == null) {
                    continue;
                }
                boolean isInst = Integer.valueOf(1).equals(cust.getType());
                long limit = isInst ? instLimit : personLimit;
                if (totalFen < limit) {
                    continue;
                }
                String featureCode = isInst ? "0502" : "0503";
                CustomerFundAccountDO acc = accCache.computeIfAbsent(list.get(0).getAccountId(),
                        fundAccountMapper::selectById);
                AmlReportRecordDO draft = buildBaseRecord(
                        "LARGE_VALUE", featureCode, book, targetDate, cust, acc,
                        totalFen, list.size(), isInst ? 65 : 60,
                        String.format("%s客户当日资金流水累计 %s 元（%d 笔），达到人行特征 %s 报送标准（>= %s 元）",
                                isInst ? "机构" : "自然人",
                                MoneyUtil.toYuanPlain(totalFen), list.size(), featureCode, MoneyUtil.toYuanPlain(limit)),
                        list);
                AmlReportRecordDO saved = amlComplianceManager.saveOrReturnExistingAmlReport(draft);
                if (saved != null) {
                    largeValueCount++;
                    createdNos.add(saved.getReportNo());
                }
            }

            // 2) 可疑交易（STR）A：当日交易风控涉黑名单命中留痕
            List<TradeRiskEvidenceDO> blacklistHits = riskEvidenceMapper.selectList(
                    new LambdaQueryWrapper<TradeRiskEvidenceDO>()
                            .eq(TradeRiskEvidenceDO::getOrgCode, book.getOrgCode())
                            .eq(TradeRiskEvidenceDO::getBlacklistHit, 1)
                            .ge(TradeRiskEvidenceDO::getCreateTime, start)
                            .lt(TradeRiskEvidenceDO::getCreateTime, end));
            Map<Long, List<TradeRiskEvidenceDO>> hitsByCust = blacklistHits.stream()
                    .collect(Collectors.groupingBy(TradeRiskEvidenceDO::getCustomerId));
            for (Map.Entry<Long, List<TradeRiskEvidenceDO>> e : hitsByCust.entrySet()) {
                CustomerDO cust = custCache.computeIfAbsent(e.getKey(), customerMapper::selectById);
                if (cust == null) {
                    continue;
                }
                CustomerFundAccountDO acc = fundAccountMapper.selectOne(
                        new LambdaQueryWrapper<CustomerFundAccountDO>()
                                .eq(CustomerFundAccountDO::getCustomerId, cust.getId())
                                .eq(CustomerFundAccountDO::getBookCode, book.getBookCode())
                                .last("LIMIT 1"));
                String evidenceNos = e.getValue().stream().map(TradeRiskEvidenceDO::getEvidenceNo)
                        .collect(Collectors.joining(","));
                AmlReportRecordDO draft = buildBaseRecord(
                        "SUSPICIOUS", "ST_AML_HIT", book, targetDate, cust, acc,
                        0L, e.getValue().size(), 92,
                        "交易风控命中反洗钱/制裁黑名单，存证编号：" + evidenceNos,
                        byCustomer.getOrDefault(cust.getId(), List.of()));
                AmlReportRecordDO saved = amlComplianceManager.saveOrReturnExistingAmlReport(draft);
                if (saved != null) {
                    suspiciousCount++;
                    createdNos.add(saved.getReportNo());
                }
            }

            // 3) 可疑交易（STR）B：该账套下尚未报送的高危资金账户异常（如 FAST_IN_OUT / STRUCTURED_SPLIT / CONFIRMED_SUSPICIOUS）
            List<FundAccountAnomalyDO> anomalies = anomalyMapper.selectList(
                    new LambdaQueryWrapper<FundAccountAnomalyDO>()
                            .eq(FundAccountAnomalyDO::getBookCode, book.getBookCode())
                            .isNull(FundAccountAnomalyDO::getRelatedAmlReportNo)
                            .ne(FundAccountAnomalyDO::getStatus, "DISMISSED")
                            .ge(FundAccountAnomalyDO::getCreateTime, start.minusDays(1))
                            .lt(FundAccountAnomalyDO::getCreateTime, end)
                            .and(w -> w.eq(FundAccountAnomalyDO::getStatus, "CONFIRMED_SUSPICIOUS")
                                    .or().eq(FundAccountAnomalyDO::getSeverity, "CRITICAL")));
            for (FundAccountAnomalyDO ano : anomalies) {
                AmlReportRecordDO saved = createStrFromAnomalyInternal(ano, book, targetDate, false);
                if (saved != null) {
                    amlComplianceManager.bindAmlReportNo(ano.getId(), saved.getReportNo());
                    suspiciousCount++;
                    createdNos.add(saved.getReportNo());
                }
            }
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("reportDate", targetDate.toString());
        res.put("scannedBooks", books.size());
        res.put("largeValueCreated", largeValueCount);
        res.put("suspiciousCreated", suspiciousCount);
        res.put("createdReportNos", createdNos);
        res.put("operator", operator);
        return res;
    }

    @Override
    public AmlReportRecordDO createFromAnomaly(FundAccountAnomalyDO anomaly, String operator) {
        if (anomaly == null) {
            throw new ServiceException(1_010_001_001, "资金账户异常记录不存在");
        }
        dataScopeService.checkBook(anomaly.getBookCode());
        FinLedgerBookDO book = ledgerBookService.getByBookCode(anomaly.getBookCode());
        return createStrFromAnomalyInternal(anomaly, book, LocalDate.now(), true);
    }

    @Override
    public AmlReportRecordDO markSubmitted(Long id, String receiptNo, String operator) {
        AmlReportRecordDO existing = getValidReport(id);
        if (!StringUtils.hasText(receiptNo)) {
            throw new ServiceException(1_010_002_003, "请填写人行反洗钱报送回执编号");
        }
        return amlComplianceManager.markAmlSubmittedAtomically(existing.getId(), receiptNo.trim(), operator);
    }

    private AmlReportRecordDO createStrFromAnomalyInternal(FundAccountAnomalyDO ano, FinLedgerBookDO book,
                                                           LocalDate reportDate, boolean forceInsertIfNew) {
        CustomerDO cust = customerMapper.selectById(ano.getCustomerId());
        if (cust == null) {
            return null;
        }
        CustomerFundAccountDO acc = fundAccountMapper.selectById(ano.getFundAccountId());
        List<CustomerFundTxnDO> recentTxns = fundTxnMapper.selectList(
                new LambdaQueryWrapper<CustomerFundTxnDO>()
                        .eq(CustomerFundTxnDO::getAccountId, ano.getFundAccountId())
                        .orderByDesc(CustomerFundTxnDO::getId)
                        .last("LIMIT 20"));
        String featureCode = switch (ano.getAnomalyType()) {
            case "FAST_IN_OUT" -> "ST_FAST_INOUT";
            case "STRUCTURED_SPLIT" -> "ST_SPLIT";
            case "DORMANT_REACTIVATED" -> "ST_DORMANT";
            case "FREQ_VERIFY_FAIL" -> "ST_VERIFY_ABUSE";
            default -> "ST_ANOMALY";
        };
        int score = "CRITICAL".equals(ano.getSeverity()) ? 88 : 72;
        AmlReportRecordDO draft = buildBaseRecord(
                "SUSPICIOUS", featureCode, book, reportDate, cust, acc,
                ano.getTriggerAmountFen() != null ? ano.getTriggerAmountFen() : 0L,
                ano.getTxnCount() != null ? ano.getTxnCount() : 0,
                score,
                "资金账户异常 [" + ano.getAnomalyNo() + "]: " + ano.getSummary(),
                recentTxns);
        AmlReportRecordDO saved = forceInsertIfNew
                ? amlComplianceManager.insertDirectAmlReport(draft)
                : amlComplianceManager.saveOrReturnExistingAmlReport(draft);
        return saved;
    }

    private AmlReportRecordDO buildBaseRecord(String reportType, String featureCode, FinLedgerBookDO book,
                                              LocalDate reportDate, CustomerDO cust, CustomerFundAccountDO acc,
                                              long totalAmountFen, int txnCount, int riskScore, String reason,
                                              List<CustomerFundTxnDO> txns) {
        String key = serialService.dateKey("AML");
        String reportNo = key + serialService.nextFormatted(key, 8);

        AmlReportRecordDO rec = new AmlReportRecordDO();
        rec.setReportNo(reportNo);
        rec.setReportType(reportType);
        rec.setFeatureCode(featureCode);
        rec.setBookCode(book != null ? book.getBookCode() : FinLedgerBookService.DEFAULT_BOOK_CODE);
        rec.setOrgCode(book != null ? DataScopeServiceImpl.normalizeOrg(book.getOrgCode()) : DataScopeInfo.DEFAULT_ORG);
        rec.setPbocOrgCode(book != null ? book.getPbocOrgCode() : "F1000000000001");
        rec.setLegalEntityName(book != null ? book.getLegalEntityName() : "汇盈通基金管理有限公司");
        rec.setReportDate(reportDate);
        rec.setCustomerId(cust.getId());
        rec.setCustomerName(cust.getName());
        rec.setCustomerType(cust.getType() != null ? cust.getType() : 0);
        rec.setCertType(cust.getCertType());
        rec.setCertNo(cust.getCertNo());
        rec.setAccountNo(acc != null ? acc.getAccountNo() : "");
        rec.setTotalAmountFen(totalAmountFen);
        rec.setTxnCount(txnCount);
        rec.setRiskScore(riskScore);
        rec.setReason(reason);
        try {
            rec.setDetailJson(jsonMapper.writeValueAsString(Map.of(
                    "bookCode", rec.getBookCode(),
                    "customerNo", cust.getCustomerNo() != null ? cust.getCustomerNo() : "",
                    "txnNos", txns == null ? List.of() : txns.stream().map(CustomerFundTxnDO::getTxnNo).toList())));
        } catch (Exception ex) {
            rec.setDetailJson("{}");
        }
        String xml = AmlXmlBuilder.buildSingleReportXml(rec, book, txns);
        rec.setXmlContent(xml);
        rec.setXmlSha256(CryptoHashUtil.sha256Hex(xml));
        rec.setStatus("DRAFT");
        return rec;
    }
}
