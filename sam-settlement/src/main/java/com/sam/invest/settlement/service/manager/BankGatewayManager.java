package com.sam.invest.settlement.service.manager;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.customer.service.CustomerFundAccountService;
import com.sam.invest.settlement.controller.gateway.vo.BankGatewayChannelSaveReqVO;
import com.sam.invest.settlement.dal.dataobject.BankCardVerifyLogDO;
import com.sam.invest.settlement.dal.dataobject.BankGatewayChannelDO;
import com.sam.invest.settlement.dal.dataobject.BankGatewayTxnDO;
import com.sam.invest.settlement.dal.mysql.BankCardVerifyLogMapper;
import com.sam.invest.settlement.dal.mysql.BankGatewayChannelMapper;
import com.sam.invest.settlement.dal.mysql.BankGatewayTxnMapper;
import com.sam.invest.settlement.service.SettlementService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 多银行资金网关原子事务 Manager：仅承载渠道配置更新、指令流水落库及终态条件状态机推进，
 * 不含 HTTP 通道外呼、Webhook 验签及 Redis Nonce 查重。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BankGatewayManager {

    private final BankGatewayChannelMapper channelMapper;
    private final BankGatewayTxnMapper gatewayTxnMapper;
    private final BankCardVerifyLogMapper verifyLogMapper;
    private final ObjectProvider<SettlementService> settlementServiceProvider;
    private final ObjectProvider<CustomerFundAccountService> fundAccountServiceProvider;

    @Transactional(rollbackFor = Exception.class)
    public BankGatewayChannelDO updateChannelAtomically(Long channelId, BankGatewayChannelSaveReqVO reqVO, String operator) {
        channelMapper.update(null, new LambdaUpdateWrapper<BankGatewayChannelDO>()
                .eq(BankGatewayChannelDO::getId, channelId)
                .set(StringUtils.hasText(reqVO.getProviderType()), BankGatewayChannelDO::getProviderType,
                        reqVO.getProviderType() != null ? reqVO.getProviderType().trim().toUpperCase() : null)
                .set(reqVO.getBankCode() != null, BankGatewayChannelDO::getBankCode,
                        Objects.toString(reqVO.getBankCode(), "").trim().toUpperCase())
                .set(StringUtils.hasText(reqVO.getSupportBiz()), BankGatewayChannelDO::getSupportBiz,
                        reqVO.getSupportBiz() != null ? reqVO.getSupportBiz().trim().toUpperCase() : null)
                .set(reqVO.getEnabled() != null, BankGatewayChannelDO::getEnabled, reqVO.getEnabled())
                .set(reqVO.getAsyncMode() != null, BankGatewayChannelDO::getAsyncMode, reqVO.getAsyncMode())
                .set(reqVO.getPriority() != null, BankGatewayChannelDO::getPriority, reqVO.getPriority())
                .set(reqVO.getEndpointUrl() != null, BankGatewayChannelDO::getEndpointUrl, Objects.toString(reqVO.getEndpointUrl(), "").trim())
                .set(reqVO.getMerchantId() != null, BankGatewayChannelDO::getMerchantId, Objects.toString(reqVO.getMerchantId(), "").trim())
                .set(StringUtils.hasText(reqVO.getSignType()), BankGatewayChannelDO::getSignType, reqVO.getSignType() != null ? reqVO.getSignType().trim().toUpperCase() : null)
                .set(StringUtils.hasText(reqVO.getStatementPath()), BankGatewayChannelDO::getStatementPath, reqVO.getStatementPath() != null ? reqVO.getStatementPath().trim() : null)
                .set(reqVO.getRemark() != null, BankGatewayChannelDO::getRemark, Objects.toString(reqVO.getRemark(), "").trim())
                .set(BankGatewayChannelDO::getUpdater, operator));
        return channelMapper.selectById(channelId);
    }

    @Transactional(rollbackFor = Exception.class)
    public void insertBillGatewayTxnAtomically(BankGatewayTxnDO txn) {
        gatewayTxnMapper.insert(txn);
    }

    @Transactional(rollbackFor = Exception.class)
    public BankGatewayTxnDO safeInsertGatewayTxnAtomically(BankGatewayTxnDO txn) {
        try {
            gatewayTxnMapper.insert(txn);
            return txn;
        } catch (DuplicateKeyException ex) {
            if (StringUtils.hasText(txn.getClientReqId())) {
                BankGatewayTxnDO existing = gatewayTxnMapper.selectOne(new LambdaQueryWrapper<BankGatewayTxnDO>()
                        .eq(BankGatewayTxnDO::getClientReqId, txn.getClientReqId())
                        .last("FOR UPDATE"));
                if (existing != null) {
                    return existing;
                }
            }
            throw ex;
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public int claimPreparedAtomically(Long txnId) {
        return gatewayTxnMapper.update(null, new LambdaUpdateWrapper<BankGatewayTxnDO>()
                .eq(BankGatewayTxnDO::getId, txnId)
                .eq(BankGatewayTxnDO::getStatus, "PREPARED")
                .set(BankGatewayTxnDO::getStatus, "PROCESSING")
                .set(BankGatewayTxnDO::getSubmittedTime, LocalDateTime.now()));
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateProviderTxnNoAtomically(Long txnId, String providerTxnNo) {
        gatewayTxnMapper.update(null, new LambdaUpdateWrapper<BankGatewayTxnDO>()
                .eq(BankGatewayTxnDO::getId, txnId)
                .eq(BankGatewayTxnDO::getStatus, "PROCESSING")
                .set(BankGatewayTxnDO::getProviderTxnNo, providerTxnNo));
    }

    @Transactional(rollbackFor = Exception.class)
    public void resetStaleProcessingToPreparedAtomically(Long txnId, LocalDateTime expectedSubmittedTime,
                                                         LocalDateTime cutoffTime) {
        gatewayTxnMapper.update(null, new LambdaUpdateWrapper<BankGatewayTxnDO>()
                .eq(BankGatewayTxnDO::getId, txnId)
                .eq(BankGatewayTxnDO::getStatus, "PROCESSING")
                .eq(BankGatewayTxnDO::getSubmittedTime, expectedSubmittedTime)
                .lt(BankGatewayTxnDO::getSubmittedTime, cutoffTime)
                .set(BankGatewayTxnDO::getStatus, "PREPARED"));
    }

    @Transactional(rollbackFor = Exception.class)
    public void touchPendingAtomically(Long txnId, String status) {
        gatewayTxnMapper.update(null, new LambdaUpdateWrapper<BankGatewayTxnDO>()
                .eq(BankGatewayTxnDO::getId, txnId)
                .eq(BankGatewayTxnDO::getStatus, status)
                .set(BankGatewayTxnDO::getUpdateTime, LocalDateTime.now()));
    }

    @Transactional(rollbackFor = Exception.class)
    public void insertVerifyLogAtomically(BankCardVerifyLogDO logRow) {
        verifyLogMapper.insert(logRow);
    }

    @Transactional(rollbackFor = Exception.class)
    public boolean settleMatchedBillGatewayTxnAtomically(Long billId, String bankTxnNo, String source) {
        BankGatewayTxnDO openTxn = gatewayTxnMapper.selectOne(new LambdaQueryWrapper<BankGatewayTxnDO>()
                .eq(BankGatewayTxnDO::getRefId, billId)
                .in(BankGatewayTxnDO::getBizType, "BILL_PAYOUT", "BILL_WITHHOLD")
                .in(BankGatewayTxnDO::getStatus, "PREPARED", "PROCESSING")
                .orderByDesc(BankGatewayTxnDO::getId)
                .last("LIMIT 1"));
        if (openTxn == null) {
            return false;
        }
        int updated = gatewayTxnMapper.update(null, new LambdaUpdateWrapper<BankGatewayTxnDO>()
                .eq(BankGatewayTxnDO::getId, openTxn.getId())
                .in(BankGatewayTxnDO::getStatus, "PREPARED", "PROCESSING")
                .set(BankGatewayTxnDO::getStatus, "SUCCESS")
                .set(StringUtils.hasText(bankTxnNo), BankGatewayTxnDO::getProviderTxnNo, bankTxnNo)
                .set(BankGatewayTxnDO::getCallbackPayload, "{\"matchedByBankFlow\":\"" + source + "\"}")
                .set(BankGatewayTxnDO::getSettledTime, LocalDateTime.now())
                .set(BankGatewayTxnDO::getUpdater, source));
        return updated > 0;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> applyTerminalOutcomeAtomically(String gatewayTxnNo, String providerTxnNo,
                                                            String targetStatus, String failReason,
                                                            String payload, String source) {
        String webhookChannel = source.startsWith("WEBHOOK:") ? source.substring("WEBHOOK:".length()) : null;
        BankGatewayTxnDO txn = StringUtils.hasText(gatewayTxnNo)
                ? gatewayTxnMapper.selectByGatewayTxnNo(gatewayTxnNo.trim())
                : (StringUtils.hasText(providerTxnNo) ? gatewayTxnMapper.selectOne(new LambdaQueryWrapper<BankGatewayTxnDO>()
                        .eq(BankGatewayTxnDO::getProviderTxnNo, providerTxnNo.trim())
                        .eq(webhookChannel != null, BankGatewayTxnDO::getChannelCode, webhookChannel)) : null);
        if (txn == null || (webhookChannel != null && !webhookChannel.equals(txn.getChannelCode()))) {
            throw new ServiceException(404, "未找到匹配的网关流水：" + (gatewayTxnNo != null ? gatewayTxnNo : providerTxnNo));
        }
        String finalStatus = normalizeTerminalStatus(targetStatus);
        if (!"SUCCESS".equals(finalStatus) && !"BOUNCED".equals(finalStatus) && !"FAILED".equals(finalStatus)) {
            throw new ServiceException(400, "非法回调状态：" + targetStatus);
        }
        boolean crossDayPostSuccessBounce = "SUCCESS".equals(txn.getStatus()) && "BOUNCED".equals(finalStatus)
                && ("BILL_PAYOUT".equals(txn.getBizType())
                || "BILL_WITHHOLD".equals(txn.getBizType())
                || "CUSTOMER_WITHDRAW".equals(txn.getBizType()));
        if (!"PROCESSING".equals(txn.getStatus()) && !"PREPARED".equals(txn.getStatus())
                && !crossDayPostSuccessBounce) {
            return terminalReplay(txn, targetStatus);
        }

        String finalReason = "SUCCESS".equals(finalStatus) ? null
                : (StringUtils.hasText(failReason) ? failReason.trim() : "银行通道退票或交易失败");
        LocalDateTime now = LocalDateTime.now();

        LambdaUpdateWrapper<BankGatewayTxnDO> guard = new LambdaUpdateWrapper<BankGatewayTxnDO>()
                .eq(BankGatewayTxnDO::getId, txn.getId());
        if (crossDayPostSuccessBounce) {
            guard.eq(BankGatewayTxnDO::getStatus, "SUCCESS");
        } else {
            guard.in(BankGatewayTxnDO::getStatus, "PROCESSING", "PREPARED");
        }
        int updated = gatewayTxnMapper.update(null, guard
                .set(BankGatewayTxnDO::getStatus, finalStatus)
                .set(StringUtils.hasText(providerTxnNo), BankGatewayTxnDO::getProviderTxnNo, providerTxnNo)
                .set(BankGatewayTxnDO::getFailReason, finalReason)
                .set(BankGatewayTxnDO::getCallbackPayload, truncate(payload, 2000))
                .set(BankGatewayTxnDO::getNotifyCount, (txn.getNotifyCount() == null ? 0 : txn.getNotifyCount()) + 1)
                .set(BankGatewayTxnDO::getSettledTime, now)
                .set(BankGatewayTxnDO::getUpdater, source));
        if (updated == 0) {
            BankGatewayTxnDO current = gatewayTxnMapper.selectOne(new LambdaQueryWrapper<BankGatewayTxnDO>()
                    .eq(BankGatewayTxnDO::getId, txn.getId()).last("FOR UPDATE"));
            if (current != null && !"PROCESSING".equals(current.getStatus())
                    && !"PREPARED".equals(current.getStatus())
                    && !("SUCCESS".equals(current.getStatus()) && "BOUNCED".equals(finalStatus))) {
                return terminalReplay(current, targetStatus);
            }
            throw new ServiceException(409, "网关流水状态并发变更，请刷新重试");
        }

        boolean success = "SUCCESS".equals(finalStatus);
        if ("BILL_PAYOUT".equals(txn.getBizType()) || "BILL_WITHHOLD".equals(txn.getBizType())) {
            SettlementService settleSvc = settlementServiceProvider.getObject();
            if (success) {
                String pNo = StringUtils.hasText(providerTxnNo) ? providerTxnNo : txn.getGatewayTxnNo();
                settleSvc.completeBillFromGateway(txn.getRefId(), pNo, source);
            } else {
                settleSvc.bounceBillFromGateway(txn.getRefId(), finalReason, source);
            }
        } else if ("CUSTOMER_RECHARGE".equals(txn.getBizType()) || "CUSTOMER_WITHDRAW".equals(txn.getBizType())) {
            if (crossDayPostSuccessBounce && "CUSTOMER_WITHDRAW".equals(txn.getBizType())) {
                fundAccountServiceProvider.getObject().refundWithdrawBounce(
                        txn.getFundAccountId(), txn.getAmount(), txn.getGatewayTxnNo(),
                        txn.getChannelCode(), finalReason);
            } else {
                fundAccountServiceProvider.getObject().settleAsyncCapitalOrder(
                        txn.getBizType(),
                        txn.getFundAccountId(),
                        txn.getAmount(),
                        txn.getGatewayTxnNo(),
                        txn.getChannelCode(),
                        success,
                        finalReason
                );
            }
        }

        Map<String, Object> result = new HashMap<>();
        result.put("idempotent", false);
        result.put("gatewayTxnNo", txn.getGatewayTxnNo());
        result.put("status", finalStatus);
        result.put("bizType", txn.getBizType());
        result.put("refNo", txn.getRefNo());
        result.put("failReason", finalReason);
        return result;
    }

    private Map<String, Object> terminalReplay(BankGatewayTxnDO txn, String reportedStatus) {
        boolean conflict = !txn.getStatus().equals(normalizeTerminalStatus(reportedStatus));
        if (conflict) {
            log.warn("[gatewayTerminal] conflicting result txn={}, recorded={}, reported={}", txn.getGatewayTxnNo(),
                    txn.getStatus(), normalizeTerminalStatus(reportedStatus));
        }
        return Map.of("idempotent", true, "conflict", conflict, "gatewayTxnNo", txn.getGatewayTxnNo(),
                "status", txn.getStatus(), "bizType", txn.getBizType());
    }

    public static String normalizeTerminalStatus(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "PROCESSING";
        }
        return switch (raw.trim().toUpperCase()) {
            case "SUCCESS", "ARRIVED", "COMPLETED", "OK" -> "SUCCESS";
            case "BOUNCED", "RETURNED", "REFUND", "REFUNDED" -> "BOUNCED";
            case "FAILED", "FAIL", "REJECTED", "ERROR" -> "FAILED";
            case "PROCESSING", "PENDING", "ACCEPTED" -> "PROCESSING";
            default -> raw.trim().toUpperCase();
        };
    }

    private static String truncate(String s, int max) {
        if (s == null || s.length() <= max) {
            return s;
        }
        return s.substring(0, max);
    }
}
