package com.sam.invest.settlement.service.flow;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.settlement.controller.flow.vo.BankReconcileImportReqVO;
import com.sam.invest.settlement.dal.dataobject.BankStatementReconcileDO;
import com.sam.invest.settlement.dal.dataobject.BankTransactionDO;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.dal.mysql.BankStatementReconcileMapper;
import com.sam.invest.settlement.dal.mysql.BankTransactionMapper;
import com.sam.invest.settlement.dal.mysql.SettlementBillMapper;
import com.sam.invest.settlement.service.BankReconcileService;
import com.sam.invest.settlement.service.SettlementService;
import com.sam.invest.settlement.service.gateway.BankGatewayService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 三方银行对账单导入与自动勾兑实现。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BankReconcileServiceImpl implements BankReconcileService {

    private static final String MATCHED = "MATCHED";
    private static final String AMOUNT_MISMATCH = "AMOUNT_MISMATCH";
    private static final String BANK_ONLY = "BANK_ONLY";
    private static final String SYS_ONLY = "SYS_ONLY";

    private static final Pattern BILL_NO_PATTERN = Pattern.compile("(JK|FK)\\d{10,16}");
    private static final Pattern ORDER_NO_PATTERN = Pattern.compile("(SG|SH)\\d{10,16}");

    private final BankStatementReconcileMapper reconcileMapper;
    private final BankTransactionMapper bankTxnMapper;
    private final SettlementBillMapper billMapper;
    private final SerialService serialService;
    private final ObjectProvider<SettlementService> settlementServiceProvider;
    private final ObjectProvider<BankGatewayService> gatewayServiceProvider;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> importAndReconcile(BankReconcileImportReqVO reqVO, String operator) {
        LocalDate statementDate = reqVO.getStatementDate() != null ? reqVO.getStatementDate() : LocalDate.now();
        List<BankReconcileImportReqVO.RowItem> rows = parseAllRows(reqVO);
        if (rows.isEmpty()) {
            throw new ServiceException(400, "对账单内容为空，请提供对账明细或 CSV 内容");
        }

        String batchKey = serialService.dateKey("DZ");
        String batchNo = batchKey + serialService.nextFormatted(batchKey, 8);

        Set<Long> matchedBillIds = loadAlreadyMatchedBillIds(statementDate);
        int matchedCount = 0;
        int mismatchCount = 0;
        int bankOnlyCount = 0;
        int autoConfirmedCount = 0;

        for (BankReconcileImportReqVO.RowItem item : rows) {
            BankStatementReconcileDO rec = new BankStatementReconcileDO();
            rec.setBatchNo(batchNo);
            rec.setStatementDate(statementDate);
            rec.setBankTxnNo(trimOrNull(item.getBankTxnNo()));
            rec.setDirection(item.getDirection() != null ? item.getDirection() : 0);
            rec.setBankAmount(item.getBankAmount() != null ? item.getBankAmount() : 0L);
            rec.setOurAccountNo(trimOrNull(item.getOurAccountNo()));
            rec.setCounterAccountNo(trimOrNull(item.getCounterAccountNo()));
            rec.setCounterAccountName(trimOrNull(item.getCounterAccountName()));
            rec.setSummary(trimOrNull(item.getSummary()));
            rec.setTxnTime(parseTxnTime(item.getTxnTime(), statementDate));
            rec.setCreator(operator);
            rec.setUpdater(operator);

            MatchResult mr = matchStatementRow(rec, matchedBillIds);
            rec.setMatchStatus(mr.status);
            rec.setBillId(mr.bill != null ? mr.bill.getId() : null);
            rec.setBillNo(mr.bill != null ? mr.bill.getBillNo() : null);
            rec.setBillAmount(mr.bill != null ? mr.bill.getAmount() : null);
            rec.setBankTxnId(mr.bankTxnId);

            if (MATCHED.equals(mr.status)) {
                rec.setResolved(1);
                rec.setResolveRemark("三方对账单自动勾兑平账");
                rec.setResolveOperator(operator);
                rec.setResolveTime(LocalDateTime.now());
                matchedCount++;
                if (mr.bill != null) {
                    matchedBillIds.add(mr.bill.getId());
                    if (tryAutoConfirmBill(mr.bill)) {
                        autoConfirmedCount++;
                    }
                }
            } else {
                BankGatewayService gwSvc = gatewayServiceProvider.getIfAvailable();
                String hint = (rec.getBankTxnNo() != null ? rec.getBankTxnNo() + " " : "")
                        + (rec.getSummary() != null ? rec.getSummary() : "");
                if (gwSvc != null && gwSvc.tryMatchBankStatementForGatewayTxn(hint, rec.getBankAmount(), rec.getBankTxnNo())) {
                    rec.setMatchStatus(MATCHED);
                    rec.setResolved(1);
                    rec.setResolveRemark("三方对账单自动核销资金网关客户充提流水");
                    rec.setResolveOperator(operator);
                    rec.setResolveTime(LocalDateTime.now());
                    matchedCount++;
                    autoConfirmedCount++;
                } else {
                    rec.setResolved(0);
                    if (AMOUNT_MISMATCH.equals(mr.status)) {
                        mismatchCount++;
                    } else {
                        bankOnlyCount++;
                    }
                }
            }
            reconcileMapper.insert(rec);
        }

        int sysOnlyCount = recordSysOnlyBills(batchNo, statementDate, matchedBillIds, operator);

        Map<String, Object> summary = new HashMap<>();
        summary.put("batchNo", batchNo);
        summary.put("statementDate", statementDate);
        summary.put("importedCount", rows.size());
        summary.put("matchedCount", matchedCount);
        summary.put("amountMismatchCount", mismatchCount);
        summary.put("bankOnlyCount", bankOnlyCount);
        summary.put("sysOnlyCount", sysOnlyCount);
        summary.put("autoConfirmedCount", autoConfirmedCount);
        return summary;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> runAutoReconcile(LocalDate statementDate, String operator) {
        LocalDate targetDate = statementDate != null ? statementDate : LocalDate.now();
        List<BankStatementReconcileDO> unresolved = reconcileMapper.selectList(
                new LambdaQueryWrapper<BankStatementReconcileDO>()
                        .eq(BankStatementReconcileDO::getStatementDate, targetDate)
                        .eq(BankStatementReconcileDO::getResolved, 0)
                        .in(BankStatementReconcileDO::getMatchStatus, BANK_ONLY, AMOUNT_MISMATCH));

        Set<Long> matchedBillIds = loadAlreadyMatchedBillIds(targetDate);
        int newlyMatched = 0;
        int autoConfirmed = 0;
        for (BankStatementReconcileDO rec : unresolved) {
            MatchResult mr = matchStatementRow(rec, matchedBillIds);
            if (MATCHED.equals(mr.status) && mr.bill != null) {
                reconcileMapper.update(null, new LambdaUpdateWrapper<BankStatementReconcileDO>()
                        .eq(BankStatementReconcileDO::getId, rec.getId())
                        .eq(BankStatementReconcileDO::getResolved, 0)
                        .set(BankStatementReconcileDO::getMatchStatus, MATCHED)
                        .set(BankStatementReconcileDO::getBillId, mr.bill.getId())
                        .set(BankStatementReconcileDO::getBillNo, mr.bill.getBillNo())
                        .set(BankStatementReconcileDO::getBillAmount, mr.bill.getAmount())
                        .set(BankStatementReconcileDO::getBankTxnId, mr.bankTxnId)
                        .set(BankStatementReconcileDO::getResolved, 1)
                        .set(BankStatementReconcileDO::getResolveRemark, "日终复核自动勾兑平账")
                        .set(BankStatementReconcileDO::getResolveOperator, operator)
                        .set(BankStatementReconcileDO::getResolveTime, LocalDateTime.now()));
                matchedBillIds.add(mr.bill.getId());
                newlyMatched++;
                if (tryAutoConfirmBill(mr.bill)) {
                    autoConfirmed++;
                }
            }
        }

        // 清理已被勾兑到的原 SYS_ONLY 记录
        if (!matchedBillIds.isEmpty()) {
            reconcileMapper.update(null, new LambdaUpdateWrapper<BankStatementReconcileDO>()
                    .eq(BankStatementReconcileDO::getStatementDate, targetDate)
                    .eq(BankStatementReconcileDO::getMatchStatus, SYS_ONLY)
                    .eq(BankStatementReconcileDO::getResolved, 0)
                    .in(BankStatementReconcileDO::getBillId, matchedBillIds)
                    .set(BankStatementReconcileDO::getResolved, 1)
                    .set(BankStatementReconcileDO::getResolveRemark, "后续银行对账单已补充到账勾兑"));
        }

        long openDiscrepancies = reconcileMapper.selectCount(new LambdaQueryWrapper<BankStatementReconcileDO>()
                .eq(BankStatementReconcileDO::getStatementDate, targetDate)
                .eq(BankStatementReconcileDO::getResolved, 0));

        Map<String, Object> res = new HashMap<>();
        res.put("statementDate", targetDate);
        res.put("newlyMatched", newlyMatched);
        res.put("autoConfirmed", autoConfirmed);
        res.put("openDiscrepancies", openDiscrepancies);
        return res;
    }

    @Override
    public PageResult<BankStatementReconcileDO> getReconcilePage(LocalDate statementDate, String matchStatus,
                                                                 Integer resolved, String batchNo,
                                                                 int pageNo, int pageSize) {
        Page<BankStatementReconcileDO> page = reconcileMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<BankStatementReconcileDO>()
                        .eq(statementDate != null, BankStatementReconcileDO::getStatementDate, statementDate)
                        .eq(StringUtils.hasText(matchStatus), BankStatementReconcileDO::getMatchStatus, matchStatus)
                        .eq(resolved != null, BankStatementReconcileDO::getResolved, resolved)
                        .eq(StringUtils.hasText(batchNo), BankStatementReconcileDO::getBatchNo, batchNo)
                        .orderByDesc(BankStatementReconcileDO::getId));
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public BankStatementReconcileDO resolve(Long id, Long billId, String remark, String operator) {
        BankStatementReconcileDO rec = reconcileMapper.selectById(id);
        if (rec == null) {
            throw new ServiceException(404, "对账勾兑记录不存在");
        }
        if (Integer.valueOf(1).equals(rec.getResolved())) {
            throw new ServiceException(400, "该对账差异已核销平账");
        }
        Long finalBillId = billId != null ? billId : rec.getBillId();
        String finalBillNo = rec.getBillNo();
        Long finalBillAmt = rec.getBillAmount();
        String newStatus = rec.getMatchStatus();

        if (billId != null) {
            SettlementBillDO bill = billMapper.selectById(billId);
            if (bill == null) {
                throw new ServiceException(404, "指定清算单据不存在");
            }
            finalBillNo = bill.getBillNo();
            finalBillAmt = bill.getAmount();
            if (rec.getBankAmount() != null && Objects.equals(rec.getBankAmount(), bill.getAmount())) {
                newStatus = MATCHED;
                tryAutoConfirmBill(bill);
            }
        }
        String note = StringUtils.hasText(remark) ? remark : "人工核销平账";
        reconcileMapper.update(null, new LambdaUpdateWrapper<BankStatementReconcileDO>()
                .eq(BankStatementReconcileDO::getId, id)
                .eq(BankStatementReconcileDO::getResolved, 0)
                .set(BankStatementReconcileDO::getBillId, finalBillId)
                .set(BankStatementReconcileDO::getBillNo, finalBillNo)
                .set(BankStatementReconcileDO::getBillAmount, finalBillAmt)
                .set(BankStatementReconcileDO::getMatchStatus, newStatus)
                .set(BankStatementReconcileDO::getResolved, 1)
                .set(BankStatementReconcileDO::getResolveRemark, note)
                .set(BankStatementReconcileDO::getResolveOperator, operator)
                .set(BankStatementReconcileDO::getResolveTime, LocalDateTime.now()));
        return reconcileMapper.selectById(id);
    }

    private record MatchResult(String status, SettlementBillDO bill, Long bankTxnId) {}

    private MatchResult matchStatementRow(BankStatementReconcileDO rec, Set<Long> alreadyMatchedBillIds) {
        Long bankTxnId = null;
        if (StringUtils.hasText(rec.getBankTxnNo())) {
            BankTransactionDO existingTxn = bankTxnMapper.selectByTxnNo(rec.getBankTxnNo());
            if (existingTxn != null) {
                bankTxnId = existingTxn.getId();
                if (existingTxn.getBillId() != null) {
                    SettlementBillDO linked = billMapper.selectById(existingTxn.getBillId());
                    if (linked != null && !alreadyMatchedBillIds.contains(linked.getId())) {
                        String st = Objects.equals(rec.getBankAmount(), linked.getAmount())
                                ? MATCHED : AMOUNT_MISMATCH;
                        return new MatchResult(st, linked, bankTxnId);
                    }
                }
            }
        }

        // 1. 摘要含单据号或订单号：优先精确锚定单据
        if (StringUtils.hasText(rec.getSummary())) {
            Matcher bm = BILL_NO_PATTERN.matcher(rec.getSummary());
            if (bm.find()) {
                SettlementBillDO bill = billMapper.selectOne(new LambdaQueryWrapper<SettlementBillDO>()
                        .eq(SettlementBillDO::getBillNo, bm.group())
                        .last("LIMIT 1"));
                if (bill != null && !alreadyMatchedBillIds.contains(bill.getId())) {
                    String st = Objects.equals(rec.getBankAmount(), bill.getAmount()) ? MATCHED : AMOUNT_MISMATCH;
                    return new MatchResult(st, bill, bankTxnId);
                }
            }
            Matcher om = ORDER_NO_PATTERN.matcher(rec.getSummary());
            if (om.find()) {
                SettlementBillDO bill = billMapper.selectOne(new LambdaQueryWrapper<SettlementBillDO>()
                        .eq(SettlementBillDO::getOrderNo, om.group())
                        .eq(rec.getDirection() != null, SettlementBillDO::getBizType, rec.getDirection())
                        .ne(SettlementBillDO::getStatus, "CANCELLED")
                        .last("LIMIT 1"));
                if (bill != null && !alreadyMatchedBillIds.contains(bill.getId())) {
                    String st = Objects.equals(rec.getBankAmount(), bill.getAmount()) ? MATCHED : AMOUNT_MISMATCH;
                    return new MatchResult(st, bill, bankTxnId);
                }
            }
        }

        // 2. 按方向 + 本方产品账号 + 精确金额匹配未核对清算单据
        LambdaQueryWrapper<SettlementBillDO> exactQw = new LambdaQueryWrapper<SettlementBillDO>()
                .eq(rec.getDirection() != null, SettlementBillDO::getBizType, rec.getDirection())
                .eq(SettlementBillDO::getAmount, rec.getBankAmount())
                .eq(StringUtils.hasText(rec.getOurAccountNo()), SettlementBillDO::getChannelAccountNo, rec.getOurAccountNo())
                .ne(SettlementBillDO::getStatus, "CANCELLED")
                .notIn(!alreadyMatchedBillIds.isEmpty(), SettlementBillDO::getId, alreadyMatchedBillIds)
                .orderByAsc(SettlementBillDO::getId)
                .last("LIMIT 1");
        SettlementBillDO exactBill = billMapper.selectOne(exactQw);
        if (exactBill != null) {
            return new MatchResult(MATCHED, exactBill, bankTxnId);
        }

        // 3. 若本方账号和对方账号在待勾兑单据中唯一存在但金额不等，标为 AMOUNT_MISMATCH
        if (StringUtils.hasText(rec.getOurAccountNo()) && StringUtils.hasText(rec.getCounterAccountNo())) {
            SettlementBillDO acctCandidate = billMapper.selectOne(new LambdaQueryWrapper<SettlementBillDO>()
                    .eq(rec.getDirection() != null, SettlementBillDO::getBizType, rec.getDirection())
                    .eq(SettlementBillDO::getChannelAccountNo, rec.getOurAccountNo())
                    .eq(SettlementBillDO::getBankAccountNo, rec.getCounterAccountNo())
                    .in(SettlementBillDO::getStatus, "PENDING", "PROCESSING", "TRANSFERRED", "ARRIVED")
                    .notIn(!alreadyMatchedBillIds.isEmpty(), SettlementBillDO::getId, alreadyMatchedBillIds)
                    .orderByDesc(SettlementBillDO::getId)
                    .last("LIMIT 1"));
            if (acctCandidate != null) {
                return new MatchResult(AMOUNT_MISMATCH, acctCandidate, bankTxnId);
            }
        }

        return new MatchResult(BANK_ONLY, null, bankTxnId);
    }

    private boolean tryAutoConfirmBill(SettlementBillDO bill) {
        SettlementService svc = settlementServiceProvider.getIfAvailable();
        if (svc == null) {
            return false;
        }
        try {
            if (Integer.valueOf(1).equals(bill.getBizType())
                    && ("TRANSFERRED".equals(bill.getStatus()) || "PROCESSING".equals(bill.getStatus()))) {
                svc.confirmPayoutArrival(bill.getId());
                return true;
            }
            if (Integer.valueOf(0).equals(bill.getBizType())
                    && ("PENDING".equals(bill.getStatus()) || "PROCESSING".equals(bill.getStatus()))) {
                svc.confirmArrival(bill.getId());
                return true;
            }
        } catch (Exception ex) {
            log.warn("[bankReconcile] auto confirm billId={} skipped: {}", bill.getId(), ex.getMessage());
        }
        return false;
    }

    private int recordSysOnlyBills(String batchNo, LocalDate statementDate,
                                   Set<Long> matchedBillIds, String operator) {
        LocalDateTime dayStart = statementDate.atStartOfDay();
        LocalDateTime dayEnd = statementDate.atTime(LocalTime.MAX);
        List<SettlementBillDO> dayBills = billMapper.selectList(new LambdaQueryWrapper<SettlementBillDO>()
                .ge(SettlementBillDO::getCreateTime, dayStart)
                .le(SettlementBillDO::getCreateTime, dayEnd)
                .in(SettlementBillDO::getStatus, "ARRIVED", "TRANSFERRED", "COMPLETED")
                .notIn(!matchedBillIds.isEmpty(), SettlementBillDO::getId, matchedBillIds));

        // 避免同一单据重复写入多条未决 SYS_ONLY
        Set<Long> existingSysOnlyBillIds = new HashSet<>();
        reconcileMapper.selectList(new LambdaQueryWrapper<BankStatementReconcileDO>()
                        .eq(BankStatementReconcileDO::getStatementDate, statementDate)
                        .eq(BankStatementReconcileDO::getMatchStatus, SYS_ONLY)
                        .eq(BankStatementReconcileDO::getResolved, 0))
                .forEach(r -> {
                    if (r.getBillId() != null) {
                        existingSysOnlyBillIds.add(r.getBillId());
                    }
                });

        int count = 0;
        for (SettlementBillDO bill : dayBills) {
            if (existingSysOnlyBillIds.contains(bill.getId())) {
                continue;
            }
            BankStatementReconcileDO sysRec = new BankStatementReconcileDO();
            sysRec.setBatchNo(batchNo);
            sysRec.setStatementDate(statementDate);
            sysRec.setDirection(bill.getBizType());
            sysRec.setOurAccountNo(bill.getChannelAccountNo());
            sysRec.setCounterAccountNo(bill.getBankAccountNo());
            sysRec.setCounterAccountName(bill.getCustomerName());
            sysRec.setBillId(bill.getId());
            sysRec.setBillNo(bill.getBillNo());
            sysRec.setBillAmount(bill.getAmount());
            sysRec.setSummary("系统清算单据未匹配银行对账单：" + bill.getBillNo());
            sysRec.setMatchStatus(SYS_ONLY);
            sysRec.setResolved(0);
            sysRec.setCreator(operator);
            sysRec.setUpdater(operator);
            reconcileMapper.insert(sysRec);
            count++;
        }
        return count;
    }

    private Set<Long> loadAlreadyMatchedBillIds(LocalDate statementDate) {
        Set<Long> ids = new HashSet<>();
        reconcileMapper.selectList(new LambdaQueryWrapper<BankStatementReconcileDO>()
                        .eq(BankStatementReconcileDO::getStatementDate, statementDate)
                        .eq(BankStatementReconcileDO::getMatchStatus, MATCHED)
                        .isNotNull(BankStatementReconcileDO::getBillId))
                .forEach(r -> ids.add(r.getBillId()));
        return ids;
    }

    private List<BankReconcileImportReqVO.RowItem> parseAllRows(BankReconcileImportReqVO reqVO) {
        List<BankReconcileImportReqVO.RowItem> list = new ArrayList<>();
        if (reqVO.getItems() != null) {
            list.addAll(reqVO.getItems());
        }
        if (StringUtils.hasText(reqVO.getCsvContent())) {
            String[] lines = reqVO.getCsvContent().split("\\r?\\n");
            for (String raw : lines) {
                String line = raw.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                String lower = line.toLowerCase();
                if (lower.startsWith("banktxnno") || lower.startsWith("流水号") || lower.startsWith("txnno")) {
                    continue;
                }
                String[] cols = line.contains("|") ? line.split("\\|", -1) : line.split(",", -1);
                if (cols.length < 3) {
                    continue;
                }
                BankReconcileImportReqVO.RowItem item = new BankReconcileImportReqVO.RowItem();
                item.setBankTxnNo(cols[0].trim());
                item.setDirection(parseIntSafe(cols[1].trim(), 0));
                item.setBankAmount(parseAmountFen(cols[2].trim()));
                if (cols.length > 3) item.setOurAccountNo(cols[3].trim());
                if (cols.length > 4) item.setCounterAccountNo(cols[4].trim());
                if (cols.length > 5) item.setCounterAccountName(cols[5].trim());
                if (cols.length > 6) item.setSummary(cols[6].trim());
                if (cols.length > 7) item.setTxnTime(cols[7].trim());
                list.add(item);
            }
        }
        return list;
    }

    private static long parseAmountFen(String raw) {
        if (!StringUtils.hasText(raw)) {
            return 0L;
        }
        if (raw.contains(".")) {
            return new BigDecimal(raw).multiply(BigDecimal.valueOf(100)).longValue();
        }
        return Long.parseLong(raw);
    }

    private static int parseIntSafe(String s, int def) {
        try {
            return Integer.parseInt(s);
        } catch (Exception e) {
            return def;
        }
    }

    private static LocalDateTime parseTxnTime(String raw, LocalDate date) {
        if (!StringUtils.hasText(raw)) {
            return date.atTime(LocalTime.NOON);
        }
        try {
            return LocalDateTime.parse(raw.replace(' ', 'T'));
        } catch (Exception e) {
            return date.atTime(LocalTime.NOON);
        }
    }

    private static String trimOrNull(String s) {
        return StringUtils.hasText(s) ? s.trim() : null;
    }
}
