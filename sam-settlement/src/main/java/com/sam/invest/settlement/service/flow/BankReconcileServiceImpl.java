package com.sam.invest.settlement.service.flow;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.settlement.controller.flow.vo.BankReconcileImportReqVO;
import com.sam.invest.settlement.dal.dataobject.BankGatewayTxnDO;
import com.sam.invest.settlement.dal.dataobject.BankStatementReconcileDO;
import com.sam.invest.settlement.dal.dataobject.BankTransactionDO;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.dal.mysql.BankStatementReconcileMapper;
import com.sam.invest.settlement.dal.mysql.BankGatewayTxnMapper;
import com.sam.invest.settlement.dal.mysql.BankTransactionMapper;
import com.sam.invest.settlement.dal.mysql.SettlementBillMapper;
import com.sam.invest.settlement.service.BankReconcileService;
import com.sam.invest.settlement.service.SettlementService;
import com.sam.invest.settlement.service.gateway.BankGatewayService;
import com.sam.invest.system.enums.ApprovalActionType;
import com.sam.invest.system.service.approval.ApprovalPolicyChecker;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 三方银行对账单导入与自动勾兑实现。
 */
@Service
@RequiredArgsConstructor
public class BankReconcileServiceImpl implements BankReconcileService {

    private static final String MATCHED = "MATCHED";
    private static final String AMOUNT_MISMATCH = "AMOUNT_MISMATCH";
    private static final String BANK_ONLY = "BANK_ONLY";
    private static final String SYS_ONLY = "SYS_ONLY";

    private static final Pattern BILL_NO_PATTERN = Pattern.compile("(JK|FK)\\d{10,16}");
    private static final Pattern ORDER_NO_PATTERN = Pattern.compile("(SG|SH)\\d{10,16}");
    private static final Pattern GATEWAY_NO_PATTERN = Pattern.compile("GW\\d{14,16}(?!\\d)");

    private final BankStatementReconcileMapper reconcileMapper;
    private final BankGatewayTxnMapper gatewayTxnMapper;
    private final BankTransactionMapper bankTxnMapper;
    private final SettlementBillMapper billMapper;
    private final SerialService serialService;
    private final ObjectProvider<SettlementService> settlementServiceProvider;
    private final ObjectProvider<BankGatewayService> gatewayServiceProvider;
    private final ApprovalPolicyChecker approvalPolicyChecker;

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
        int duplicates = 0;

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
            if (rec.getBankAmount() <= 0 || (rec.getDirection() != 0 && rec.getDirection() != 1)) {
                throw new ServiceException(400, "对账流水金额须大于零，方向须为 0 或 1");
            }
            rec.setReplayKey(StringUtils.hasText(rec.getBankTxnNo())
                    ? replayKey("BANK", statementDate, rec.getOurAccountNo(), rec.getBankTxnNo())
                    : replayKey("BANK_CONTENT", statementDate, rec.getDirection(), rec.getOurAccountNo(),
                            rec.getCounterAccountNo(), rec.getBankAmount(), rec.getTxnTime(), rec.getSummary()));
            rec.setMatchStatus(BANK_ONLY);
            rec.setResolved(0);
            BankStatementReconcileDO replay = findLegacyStatement(rec);
            if (replay == null && !insertOnce(rec)) {
                replay = reconcileMapper.selectOne(new LambdaQueryWrapper<BankStatementReconcileDO>()
                        .eq(BankStatementReconcileDO::getReplayKey, rec.getReplayKey()).last("FOR UPDATE"));
                if (replay == null) {
                    throw new ServiceException(409, "对账流水重复，请重新查询");
                }
            }
            if (replay != null) {
                if (!Objects.equals(replay.getDirection(), rec.getDirection())
                        || !Objects.equals(replay.getBankAmount(), rec.getBankAmount())) {
                    throw new ServiceException(409, "银行流水号已导入，金额或方向与历史记录不一致");
                }
                duplicates++;
                continue;
            }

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
                if (BANK_ONLY.equals(mr.status) && hasGatewayReference(rec) && matchGateway(rec)) {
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
            reconcileMapper.updateById(rec);
        }

        int sysOnlyCount = recordSysOnlyBills(batchNo, statementDate, matchedBillIds, operator);

        Map<String, Object> summary = new HashMap<>();
        summary.put("batchNo", batchNo);
        summary.put("statementDate", statementDate);
        summary.put("importedCount", rows.size() - duplicates);
        summary.put("duplicateCount", duplicates);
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
            boolean gatewayMatched = BANK_ONLY.equals(mr.status) && hasGatewayReference(rec) && matchGateway(rec);
            if (gatewayMatched) {
                int updated = reconcileMapper.update(null, new LambdaUpdateWrapper<BankStatementReconcileDO>()
                        .eq(BankStatementReconcileDO::getId, rec.getId())
                        .eq(BankStatementReconcileDO::getResolved, 0)
                        .set(BankStatementReconcileDO::getMatchStatus, MATCHED)
                        .set(BankStatementReconcileDO::getResolved, 1)
                        .set(BankStatementReconcileDO::getResolveRemark, "日终复核资金网关流水")
                        .set(BankStatementReconcileDO::getResolveOperator, operator)
                        .set(BankStatementReconcileDO::getResolveTime, LocalDateTime.now()));
                newlyMatched += updated;
                continue;
            }
            if (MATCHED.equals(mr.status) && mr.bill != null) {
                int updated = reconcileMapper.update(null, new LambdaUpdateWrapper<BankStatementReconcileDO>()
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
                if (updated == 0) {
                    continue;
                }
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
                    .le(BankStatementReconcileDO::getStatementDate, targetDate)
                    .eq(BankStatementReconcileDO::getMatchStatus, SYS_ONLY)
                    .eq(BankStatementReconcileDO::getResolved, 0)
                    .in(BankStatementReconcileDO::getBillId, matchedBillIds)
                    .set(BankStatementReconcileDO::getResolved, 1)
                    .set(BankStatementReconcileDO::getResolveRemark, "后续银行对账单已补充到账勾兑"));
        }

        String batchKey = serialService.dateKey("DZ");
        String batchNo = batchKey + serialService.nextFormatted(batchKey, 8);
        int newSysOnly = recordSysOnlyBills(batchNo, targetDate, matchedBillIds, operator);
        long openDiscrepancies = reconcileMapper.selectCount(new LambdaQueryWrapper<BankStatementReconcileDO>()
                .eq(BankStatementReconcileDO::getStatementDate, targetDate)
                .eq(BankStatementReconcileDO::getResolved, 0));
        long carriedDiscrepancies = reconcileMapper.selectCount(new LambdaQueryWrapper<BankStatementReconcileDO>()
                .lt(BankStatementReconcileDO::getStatementDate, targetDate)
                .eq(BankStatementReconcileDO::getResolved, 0));
        long processingBills = billMapper.selectCount(new LambdaQueryWrapper<SettlementBillDO>()
                .lt(SettlementBillDO::getCreateTime, targetDate.plusDays(1).atStartOfDay())
                .eq(SettlementBillDO::getStatus, "PROCESSING"));
        LocalDateTime start = targetDate.atStartOfDay();
        LocalDateTime end = targetDate.plusDays(1).atStartOfDay();
        long fundLedgerDifferences = billMapper.countFundLedgerDiffs(start, end)
                + gatewayTxnMapper.countFundLedgerDiffs(start, end);

        Map<String, Object> res = new HashMap<>();
        res.put("statementDate", targetDate);
        res.put("newlyMatched", newlyMatched);
        res.put("autoConfirmed", autoConfirmed);
        res.put("openDiscrepancies", openDiscrepancies);
        res.put("carriedDiscrepancies", carriedDiscrepancies);
        res.put("processingBills", processingBills);
        res.put("fundLedgerDifferences", fundLedgerDifferences);
        res.put("newSysOnly", newSysOnly);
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
        long amt = rec.getBankAmount() != null ? Math.abs(rec.getBankAmount())
                : (rec.getBillAmount() != null ? Math.abs(rec.getBillAmount()) : 0L);
        approvalPolicyChecker.checkDirectAllowed(ApprovalActionType.MANUAL_ARRIVAL_RESOLVE, amt,
                "银行未达账/错账人工处理已启用双人复核，请提交复核工单审批后生效");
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

    private BankStatementReconcileDO findLegacyStatement(BankStatementReconcileDO row) {
        LambdaQueryWrapper<BankStatementReconcileDO> query = new LambdaQueryWrapper<BankStatementReconcileDO>()
                .isNull(BankStatementReconcileDO::getReplayKey)
                .ne(BankStatementReconcileDO::getMatchStatus, SYS_ONLY)
                .eq(BankStatementReconcileDO::getStatementDate, row.getStatementDate());
        if (StringUtils.hasText(row.getOurAccountNo())) {
            query.eq(BankStatementReconcileDO::getOurAccountNo, row.getOurAccountNo());
        } else {
            query.isNull(BankStatementReconcileDO::getOurAccountNo);
        }
        if (StringUtils.hasText(row.getBankTxnNo())) {
            query.eq(BankStatementReconcileDO::getBankTxnNo, row.getBankTxnNo());
        } else {
            query.isNull(BankStatementReconcileDO::getBankTxnNo)
                    .eq(BankStatementReconcileDO::getDirection, row.getDirection())
                    .eq(BankStatementReconcileDO::getBankAmount, row.getBankAmount())
                    .eq(BankStatementReconcileDO::getTxnTime, row.getTxnTime());
            if (row.getCounterAccountNo() == null) {
                query.isNull(BankStatementReconcileDO::getCounterAccountNo);
            } else {
                query.eq(BankStatementReconcileDO::getCounterAccountNo, row.getCounterAccountNo());
            }
            if (row.getSummary() == null) {
                query.isNull(BankStatementReconcileDO::getSummary);
            } else {
                query.eq(BankStatementReconcileDO::getSummary, row.getSummary());
            }
        }
        return reconcileMapper.selectOne(query.orderByAsc(BankStatementReconcileDO::getId).last("LIMIT 1"));
    }

    private boolean insertOnce(BankStatementReconcileDO row) {
        try {
            reconcileMapper.insert(row);
            return true;
        } catch (DuplicateKeyException ex) {
            return false;
        }
    }

    private static String replayKey(Object... parts) {
        StringBuilder key = new StringBuilder();
        for (Object part : parts) {
            if (part == null) {
                key.append("-1:");
            } else {
                String value = part.toString();
                key.append(value.length()).append(':').append(value);
            }
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(key.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String gatewayHint(BankStatementReconcileDO row) {
        return Objects.toString(row.getBankTxnNo(), "") + " " + Objects.toString(row.getSummary(), "");
    }

    private static boolean hasGatewayReference(BankStatementReconcileDO row) {
        return GATEWAY_NO_PATTERN.matcher(gatewayHint(row)).find();
    }

    private boolean matchGateway(BankStatementReconcileDO row) {
        BankGatewayService service = gatewayServiceProvider.getIfAvailable();
        return service != null && service.tryMatchBankStatementForGatewayTxn(gatewayHint(row), row.getBankAmount(),
                row.getBankTxnNo(), row.getDirection(), row.getCounterAccountNo());
    }

    private MatchResult matchStatementRow(BankStatementReconcileDO rec, Set<Long> alreadyMatchedBillIds) {
        Long bankTxnId = null;
        Matcher gatewayRef = GATEWAY_NO_PATTERN.matcher(gatewayHint(rec));
        if (gatewayRef.find()) {
            BankGatewayTxnDO instruction = gatewayTxnMapper.selectByGatewayTxnNo(gatewayRef.group());
            if (instruction != null && ("BILL_PAYOUT".equals(instruction.getBizType())
                    || "BILL_WITHHOLD".equals(instruction.getBizType()))
                    && ("PROCESSING".equals(instruction.getStatus()) || "SUCCESS".equals(instruction.getStatus()))) {
                SettlementBillDO bill = billMapper.selectById(instruction.getRefId());
                if (canMatchBill(rec, bill, alreadyMatchedBillIds)) {
                    String status = Objects.equals(rec.getBankAmount(), instruction.getAmount())
                            && Objects.equals(rec.getBankAmount(), bill.getAmount()) ? MATCHED : AMOUNT_MISMATCH;
                    return new MatchResult(status, bill, null);
                }
            }
            return new MatchResult(BANK_ONLY, null, null);
        }
        if (StringUtils.hasText(rec.getBankTxnNo())) {
            BankTransactionDO existingTxn = bankTxnMapper.selectByTxnNo(rec.getBankTxnNo());
            if (existingTxn != null) {
                bankTxnId = existingTxn.getId();
                if (existingTxn.getBillId() != null) {
                    SettlementBillDO linked = billMapper.selectById(existingTxn.getBillId());
                    if (canMatchBill(rec, linked, alreadyMatchedBillIds)) {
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
                if (canMatchBill(rec, bill, alreadyMatchedBillIds)) {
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
                if (canMatchBill(rec, bill, alreadyMatchedBillIds)) {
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
                .eq(StringUtils.hasText(rec.getCounterAccountNo()), SettlementBillDO::getBankAccountNo, rec.getCounterAccountNo())
                .ge(SettlementBillDO::getCreateTime, rec.getStatementDate().atStartOfDay())
                .lt(SettlementBillDO::getCreateTime, rec.getStatementDate().plusDays(1).atStartOfDay())
                .ne(SettlementBillDO::getStatus, "CANCELLED")
                .notExists("SELECT 1 FROM bank_statement_reconcile r WHERE r.bill_id = settlement_bill.id"
                        + " AND r.match_status = 'MATCHED' AND r.resolved = 1 AND r.deleted = 0")
                .notIn(!alreadyMatchedBillIds.isEmpty(), SettlementBillDO::getId, alreadyMatchedBillIds)
                .orderByAsc(SettlementBillDO::getId)
                .last("LIMIT 2");
        if (StringUtils.hasText(rec.getOurAccountNo()) && StringUtils.hasText(rec.getCounterAccountNo())) {
            List<SettlementBillDO> candidates = billMapper.selectList(exactQw);
            if (candidates.size() == 1) {
                return new MatchResult(MATCHED, candidates.getFirst(), bankTxnId);
            }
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

    private boolean canMatchBill(BankStatementReconcileDO row, SettlementBillDO bill, Set<Long> matchedIds) {
        return bill != null && !matchedIds.contains(bill.getId()) && !"CANCELLED".equals(bill.getStatus())
                && Objects.equals(row.getDirection(), bill.getBizType())
                && (!StringUtils.hasText(row.getOurAccountNo()) || Objects.equals(row.getOurAccountNo(), bill.getChannelAccountNo()))
                && (!StringUtils.hasText(row.getCounterAccountNo()) || Objects.equals(row.getCounterAccountNo(), bill.getBankAccountNo()))
                && !reconcileMapper.exists(new LambdaQueryWrapper<BankStatementReconcileDO>()
                        .eq(BankStatementReconcileDO::getBillId, bill.getId())
                        .eq(BankStatementReconcileDO::getMatchStatus, MATCHED)
                        .eq(BankStatementReconcileDO::getResolved, 1));
    }

    private boolean tryAutoConfirmBill(SettlementBillDO bill) {
        SettlementService svc = settlementServiceProvider.getIfAvailable();
        if (svc == null) {
            return false;
        }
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
        return false;
    }

    private int recordSysOnlyBills(String batchNo, LocalDate statementDate,
                                   Set<Long> matchedBillIds, String operator) {
        LocalDateTime dayStart = statementDate.atStartOfDay();
        LocalDateTime dayEnd = statementDate.plusDays(1).atStartOfDay();
        List<SettlementBillDO> dayBills = billMapper.selectList(new LambdaQueryWrapper<SettlementBillDO>()
                .and(w -> w.ge(SettlementBillDO::getConfirmTime, dayStart).lt(SettlementBillDO::getConfirmTime, dayEnd)
                        .or(fallback -> fallback.isNull(SettlementBillDO::getConfirmTime)
                                .ge(SettlementBillDO::getCreateTime, dayStart).lt(SettlementBillDO::getCreateTime, dayEnd)))
                .in(SettlementBillDO::getStatus, "ARRIVED", "TRANSFERRED", "COMPLETED")
                .notIn(!matchedBillIds.isEmpty(), SettlementBillDO::getId, matchedBillIds));

        // 存量记录也参与防重，保留已核销差异的结论。
        Set<Long> existingSysOnlyBillIds = new HashSet<>();
        reconcileMapper.selectList(new LambdaQueryWrapper<BankStatementReconcileDO>()
                        .eq(BankStatementReconcileDO::getStatementDate, statementDate)
                        .eq(BankStatementReconcileDO::getMatchStatus, SYS_ONLY))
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
            sysRec.setReplayKey(replayKey(SYS_ONLY, statementDate, bill.getId()));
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
            if (insertOnce(sysRec)) {
                count++;
            }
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
