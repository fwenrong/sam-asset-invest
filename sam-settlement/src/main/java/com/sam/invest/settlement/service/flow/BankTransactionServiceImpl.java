package com.sam.invest.settlement.service.flow;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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
import com.sam.invest.settlement.service.manager.BankFlowManager;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.service.TradeOrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Objects;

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
    private final BankFlowManager bankFlowManager;
    private final DataScopeService dataScopeService;

    @Override
    public PageResult<BankTransactionDO> getFlowPage(FlowPageReqVO pageReqVO) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        Page<BankTransactionDO> page = txnMapper.selectPage(new Page<>(pageReqVO.getPageNo(), pageReqVO.getPageSize()),
                new LambdaQueryWrapper<BankTransactionDO>()
                        .eq(!scope.isAllOrg() && !scope.isBookRestricted(), BankTransactionDO::getBookCode, scope.getBookCode())
                        .in(scope.isBookRestricted(), BankTransactionDO::getBookCode, scope.getAllowedBookCodes())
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
    public Long recordManual(FlowCreateReqVO reqVO) {
        if (txnMapper.selectByTxnNo(reqVO.getTxnNo()) != null) {
            throw ErrorCodeConstants.FLOW_TXN_DUPLICATE.exception();
        }
        String operator = getUsernameOrSystem();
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
        txn.setBookCode(dataScopeService.resolveBookForWrite(null, null));
        txn.setCreator(operator);
        txn.setUpdater(operator);
        return bankFlowManager.recordManualAndAutoMatchAtomically(txn, operator);
    }

    @Override
    public void recordOutflow(SettlementBillDO bill, String channelTxnNo, String channelName) {
        if (txnMapper.selectByTxnNo(channelTxnNo) != null) {
            return;
        }
        String operator = getUsernameOrSystem();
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
        txn.setBookCode(StringUtils.hasText(bill.getBookCode()) ? bill.getBookCode()
                : dataScopeService.resolveBookForWrite(null, bill.getOrgCode()));
        txn.setCreator(operator);
        txn.setUpdater(operator);
        bankFlowManager.recordOutflowAtomically(txn, bill, operator);
    }

    @Override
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
        if (StringUtils.hasText(txn.getBookCode())) {
            dataScopeService.checkBook(txn.getBookCode());
        }
        dataScopeService.checkOrg(bill.getOrgCode());
        if (StringUtils.hasText(bill.getBookCode())) {
            dataScopeService.checkBook(bill.getBookCode());
        }
        if (StringUtils.hasText(txn.getBookCode()) && StringUtils.hasText(bill.getBookCode())
                && !txn.getBookCode().equalsIgnoreCase(bill.getBookCode())) {
            throw new ServiceException(403, "银行流水与清算单据所属账套不一致，禁止跨账套匹配");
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
        bankFlowManager.manualMatchAtomically(txn, bill, getUsernameOrSystem());
    }

    private Long resolveProductId(SettlementBillDO bill) {
        if (bill.getProductId() != null) {
            return bill.getProductId();
        }
        if (bill.getOrderId() == null) {
            return null;
        }
        TradeOrderDO order = tradeOrderService.getValidOrder(bill.getOrderId());
        return order.getProductId();
    }
}
