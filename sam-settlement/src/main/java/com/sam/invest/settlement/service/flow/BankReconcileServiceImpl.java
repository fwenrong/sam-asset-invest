package com.sam.invest.settlement.service.flow;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.settlement.controller.flow.vo.BankReconcileImportReqVO;
import com.sam.invest.settlement.dal.dataobject.BankStatementReconcileDO;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.dal.mysql.BankStatementReconcileMapper;
import com.sam.invest.settlement.dal.mysql.SettlementBillMapper;
import com.sam.invest.settlement.service.BankReconcileService;
import com.sam.invest.settlement.service.manager.BankFlowManager;
import com.sam.invest.system.enums.ApprovalActionType;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.approval.ApprovalPolicyChecker;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 三方银行对账单导入与自动勾兑实现。
 */
@Service
@RequiredArgsConstructor
public class BankReconcileServiceImpl implements BankReconcileService {

    private static final String BANK_ONLY = "BANK_ONLY";

    private final BankStatementReconcileMapper reconcileMapper;
    private final SettlementBillMapper billMapper;
    private final SerialService serialService;
    private final ApprovalPolicyChecker approvalPolicyChecker;
    private final DataScopeService dataScopeService;
    private final BankFlowManager bankFlowManager;

    @Override
    public Map<String, Object> importAndReconcile(BankReconcileImportReqVO reqVO, String operator) {
        LocalDate statementDate = reqVO.getStatementDate() != null ? reqVO.getStatementDate() : LocalDate.now();
        List<BankReconcileImportReqVO.RowItem> rows = parseAllRows(reqVO);
        if (rows.isEmpty()) {
            throw new ServiceException(400, "对账单内容为空，请提供对账明细或 CSV 内容");
        }

        String batchKey = serialService.dateKey("DZ");
        String batchNo = batchKey + serialService.nextFormatted(batchKey, 8);

        List<BankStatementReconcileDO> preparedRows = new ArrayList<>(rows.size());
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
                    ? BankFlowManager.replayKey("BANK", statementDate, rec.getOurAccountNo(), rec.getBankTxnNo())
                    : BankFlowManager.replayKey("BANK_CONTENT", statementDate, rec.getDirection(), rec.getOurAccountNo(),
                            rec.getCounterAccountNo(), rec.getBankAmount(), rec.getTxnTime(), rec.getSummary()));
            rec.setMatchStatus(BANK_ONLY);
            rec.setResolved(0);
            preparedRows.add(rec);
        }
        return bankFlowManager.importAndReconcileAtomically(statementDate, batchNo, preparedRows, operator);
    }

    @Override
    public Map<String, Object> runAutoReconcile(LocalDate statementDate, String operator) {
        LocalDate targetDate = statementDate != null ? statementDate : LocalDate.now();
        String batchKey = serialService.dateKey("DZ");
        String batchNo = batchKey + serialService.nextFormatted(batchKey, 8);
        return bankFlowManager.runAutoReconcileAtomically(targetDate, batchNo, operator);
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
    public BankStatementReconcileDO resolve(Long id, Long billId, String remark, String operator) {
        BankStatementReconcileDO rec = reconcileMapper.selectById(id);
        if (rec == null) {
            throw new ServiceException(404, "对账勾兑记录不存在");
        }
        if (Integer.valueOf(1).equals(rec.getResolved())) {
            throw new ServiceException(400, "该对账差异已核销平账");
        }
        if (rec.getBillId() != null) {
            SettlementBillDO recBill = billMapper.selectById(rec.getBillId());
            if (recBill != null) {
                dataScopeService.checkOrg(recBill.getOrgCode());
                if (StringUtils.hasText(recBill.getBookCode())) {
                    dataScopeService.checkBook(recBill.getBookCode());
                }
            }
        }
        if (billId != null) {
            SettlementBillDO targetBill = billMapper.selectById(billId);
            if (targetBill == null) {
                throw new ServiceException(404, "指定清算单据不存在");
            }
            dataScopeService.checkOrg(targetBill.getOrgCode());
            if (StringUtils.hasText(targetBill.getBookCode())) {
                dataScopeService.checkBook(targetBill.getBookCode());
            }
        }
        long amt = rec.getBankAmount() != null ? Math.abs(rec.getBankAmount())
                : (rec.getBillAmount() != null ? Math.abs(rec.getBillAmount()) : 0L);
        approvalPolicyChecker.checkDirectAllowed(ApprovalActionType.MANUAL_ARRIVAL_RESOLVE, amt,
                "银行未达账/错账人工处理已启用双人复核，请提交复核工单审批后生效");
        return bankFlowManager.resolveAtomically(rec, billId, remark, operator);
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
