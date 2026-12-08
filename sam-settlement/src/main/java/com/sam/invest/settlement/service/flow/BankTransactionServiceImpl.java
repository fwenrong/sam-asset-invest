package com.sam.invest.settlement.service.flow;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.settlement.controller.flow.vo.FlowCreateReqVO;
import com.sam.invest.settlement.controller.flow.vo.FlowPageReqVO;
import com.sam.invest.settlement.dal.dataobject.BankTransactionDO;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.dal.mysql.BankTransactionMapper;
import com.sam.invest.settlement.dal.mysql.SettlementBillMapper;
import com.sam.invest.settlement.enums.ErrorCodeConstants;
import com.sam.invest.settlement.service.BankTransactionService;
import com.sam.invest.settlement.service.SettlementService;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.service.TradeOrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import static com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem;

/**
 * 银行流水实现。
 *
 * <p>依赖说明：匹配命中后需调用清算服务确认到账，而清算服务在划款时又会调用本服务
 * （ObjectProvider 延迟查找避免构造器循环依赖）；确认到账内部有
 * 「UPDATE ... WHERE status=TRANSFERRED」并发守卫，重复确认是安全的。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BankTransactionServiceImpl implements BankTransactionService {

    private static final int DIRECTION_OUTFLOW = 1;
    private static final String STATUS_UNMATCHED = "UNMATCHED";
    private static final String STATUS_MATCHED = "MATCHED";
    private static final int BIZ_REDEEM_BILL = 1;

    private final BankTransactionMapper txnMapper;
    private final SettlementBillMapper billMapper;
    private final TradeOrderService tradeOrderService;
    private final ObjectProvider<SettlementService> settlementServiceProvider;

    @Override
    public PageResult<BankTransactionDO> getFlowPage(FlowPageReqVO pageReqVO) {
        Page<BankTransactionDO> page = txnMapper.selectPage(new Page<>(pageReqVO.getPageNo(), pageReqVO.getPageSize()),
                new LambdaQueryWrapper<BankTransactionDO>()
                        .eq(pageReqVO.getDirection() != null, BankTransactionDO::getDirection, pageReqVO.getDirection())
                        .eq(StringUtils.hasText(pageReqVO.getStatus()), BankTransactionDO::getStatus, pageReqVO.getStatus())
                        .and(StringUtils.hasText(pageReqVO.getKeyword()), w -> w
                                .like(BankTransactionDO::getTxnNo, pageReqVO.getKeyword())
                                .or().like(BankTransactionDO::getAccountNo, pageReqVO.getKeyword())
                                .or().like(BankTransactionDO::getCounterAccountNo, pageReqVO.getKeyword())
                                .or().like(BankTransactionDO::getCounterAccountName, pageReqVO.getKeyword()))
                        .orderByDesc(BankTransactionDO::getId));
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long recordManual(FlowCreateReqVO reqVO) {
        if (txnMapper.selectByTxnNo(reqVO.getTxnNo()) != null) {
            throw ErrorCodeConstants.FLOW_TXN_DUPLICATE.exception();
        }
        BankTransactionDO txn = new BankTransactionDO();
        txn.setTxnNo(reqVO.getTxnNo());
        txn.setDirection(reqVO.getDirection());
        txn.setAmount(reqVO.getAmount());
        txn.setAccountNo(reqVO.getAccountNo());
        txn.setCounterAccountNo(reqVO.getCounterAccountNo());
        txn.setCounterAccountName(reqVO.getCounterAccountName());
        txn.setProductId(reqVO.getProductId());
        txn.setSummary(reqVO.getSummary());
        txn.setTxnTime(reqVO.getTxnTime() != null ? reqVO.getTxnTime() : LocalDateTime.now());
        txn.setChannel("manual");
        txn.setStatus(STATUS_UNMATCHED);
        txn.setCreator(getUsernameOrSystem());
        txn.setUpdater(getUsernameOrSystem());
        try {
            txnMapper.insert(txn);
        } catch (DuplicateKeyException ex) {
            throw ErrorCodeConstants.FLOW_TXN_DUPLICATE.exception();
        }
        autoMatchAndConfirm(txn);
        return txn.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void recordOutflow(SettlementBillDO bill, String channelTxnNo, String channelName) {
        if (txnMapper.selectByTxnNo(channelTxnNo) != null) {
            // 通道流水号重复：划款重试幂等，不重复落库
            return;
        }
        BankTransactionDO txn = new BankTransactionDO();
        txn.setTxnNo(channelTxnNo);
        txn.setDirection(DIRECTION_OUTFLOW);
        txn.setAmount(bill.getAmount());
        txn.setAccountNo(bill.getChannelAccountNo());
        txn.setCounterAccountNo(bill.getBankAccountNo());
        txn.setCounterAccountName(bill.getCustomerName());
        txn.setProductId(resolveProductId(bill));
        txn.setSummary("返款划款 " + bill.getBillNo());
        txn.setTxnTime(LocalDateTime.now());
        txn.setChannel(channelName);
        txn.setStatus(STATUS_UNMATCHED);
        txn.setCreator(getUsernameOrSystem());
        txn.setUpdater(getUsernameOrSystem());
        try {
            txnMapper.insert(txn);
        } catch (DuplicateKeyException ex) {
            return;
        }
        // 已配置产品专户时直接精确绑定当前单据，避免同产品同金额多客户错配；未配专户转人工匹配
        if (StringUtils.hasText(bill.getChannelAccountNo())) {
            bindMatch(txn, bill.getId());
            settleService().confirmPayoutArrival(bill.getId());
            log.info("[recordOutflow] direct matched txnNo={} to billNo={}", channelTxnNo, bill.getBillNo());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void manualMatch(Long txnId, Long billId) {
        BankTransactionDO txn = txnMapper.selectById(txnId);
        if (txn == null) {
            throw ErrorCodeConstants.FLOW_NOT_EXISTS.exception();
        }
        if (!STATUS_UNMATCHED.equals(txn.getStatus())) {
            throw ErrorCodeConstants.FLOW_STATUS_INVALID.exception();
        }
        SettlementBillDO bill = billMapper.selectById(billId);
        if (bill == null) {
            throw ErrorCodeConstants.BILL_NOT_EXISTS.exception();
        }
        if (bill.getBizType() == null || bill.getBizType() != BIZ_REDEEM_BILL) {
            throw new ServiceException(400, "仅返款单可进行流水匹配");
        }
        if (!"TRANSFERRED".equals(bill.getStatus()) && !"PROCESSING".equals(bill.getStatus())) {
            throw new ServiceException(400, "返款单须为「已划出」或「网关受理中」状态才可确认到账");
        }
        if (!Objects.equals(txn.getAmount(), bill.getAmount())) {
            throw ErrorCodeConstants.FLOW_BILL_MISMATCH.exception();
        }
        bindMatch(txn, bill.getId());
        settleService().confirmPayoutArrival(bill.getId());
        log.info("[manualMatch] flow txnNo={} matched billNo={}, operator={}",
                txn.getTxnNo(), bill.getBillNo(), getUsernameOrSystem());
    }

    /** 出金流水自动匹配：金额 + 本方账户（产品专户）一致的最早待到账返款单，命中即确认到账 */
    private Optional<Long> autoMatch(BankTransactionDO txn) {
        if (txn.getDirection() == null || txn.getDirection() != DIRECTION_OUTFLOW
                || !StringUtils.hasText(txn.getAccountNo())) {
            // 入金流水/缺本方账户：暂不支持自动匹配，转人工
            return Optional.empty();
        }
        SettlementBillDO bill = billMapper.selectOne(new LambdaQueryWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getBizType, BIZ_REDEEM_BILL)
                .in(SettlementBillDO::getStatus, "TRANSFERRED", "PROCESSING")
                .eq(SettlementBillDO::getAmount, txn.getAmount())
                .eq(SettlementBillDO::getChannelAccountNo, txn.getAccountNo())
                .orderByAsc(SettlementBillDO::getId)
                .last("LIMIT 1"));
        if (bill == null) {
            return Optional.empty();
        }
        bindMatch(txn, bill.getId());
        log.info("[autoMatch] flow txnNo={} matched billNo={}", txn.getTxnNo(), bill.getBillNo());
        return Optional.of(bill.getId());
    }

    private void autoMatchAndConfirm(BankTransactionDO txn) {
        autoMatch(txn).ifPresent(billId -> settleService().confirmPayoutArrival(billId));
    }

    private void bindMatch(BankTransactionDO txn, Long billId) {
        String operator = getUsernameOrSystem();
        LocalDateTime now = LocalDateTime.now();
        int updated = txnMapper.update(null, new LambdaUpdateWrapper<BankTransactionDO>()
                .eq(BankTransactionDO::getId, txn.getId())
                .eq(BankTransactionDO::getStatus, STATUS_UNMATCHED)
                .set(BankTransactionDO::getStatus, STATUS_MATCHED)
                .set(BankTransactionDO::getBillId, billId)
                .set(BankTransactionDO::getMatchedTime, now)
                .set(BankTransactionDO::getUpdater, operator));
        if (updated == 0) {
            throw ErrorCodeConstants.FLOW_STATUS_INVALID.exception();
        }
        txn.setStatus(STATUS_MATCHED);
        txn.setBillId(billId);
        txn.setMatchedTime(now);
    }

    private SettlementService settleService() {
        return settlementServiceProvider.getObject();
    }

    private Long resolveProductId(SettlementBillDO bill) {
        if (bill.getOrderId() == null) {
            return null;
        }
        TradeOrderDO order = tradeOrderService.getValidOrder(bill.getOrderId());
        return order.getProductId();
    }
}
