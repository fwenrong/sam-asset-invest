package com.sam.invest.settlement.service.approval;

import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.service.SettlementService;
import com.sam.invest.system.dal.dataobject.ApprovalRequestDO;
import com.sam.invest.system.enums.ApprovalActionType;
import com.sam.invest.system.service.approval.ApprovalExecutionResult;
import com.sam.invest.system.service.approval.ApprovalPreparedTask;
import com.sam.invest.system.service.approval.ApprovalTaskHandler;
import com.sam.invest.system.service.scope.DataScopeServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 大额/高风险赎回出款放行双人复核处理器（PAYOUT_RELEASE）。
 */
@Component
@RequiredArgsConstructor
public class PayoutReleaseApprovalHandler implements ApprovalTaskHandler {

    private final SettlementService settlementService;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Override
    public String actionType() {
        return ApprovalActionType.PAYOUT_RELEASE;
    }

    @Override
    public ApprovalPreparedTask prepare(String payloadJson, String reason) {
        Map<String, Object> root = parseMap(payloadJson);
        long billId = asLong(root, "billId");
        SettlementBillDO bill = settlementService.getBillDetail(billId);
        if (!"PENDING".equals(bill.getStatus()) || bill.getBizType() == null || bill.getBizType() != 1) {
            throw new ServiceException(400, "仅待划款（PENDING）状态的返款单可提交出款复核");
        }
        Map<String, Object> before = snapshot(bill);
        return ApprovalPreparedTask.builder()
                .bizKey("BILL:" + bill.getId())
                .bizTitle("出款放行 " + bill.getBillNo() + " / " + bill.getCustomerName())
                .orgCode(DataScopeServiceImpl.normalizeOrg(bill.getOrgCode()))
                .amountFen(bill.getAmount())
                .normalizedPayloadJson(payloadJson)
                .beforeValueJson(toJson(before))
                .build();
    }

    @Override
    public ApprovalExecutionResult execute(ApprovalRequestDO request) {
        Map<String, Object> root = parseMap(request.getPayloadJson());
        long billId = asLong(root, "billId");
        String channelCode = asStr(root, "channelCode");
        settlementService.executeTransfer(billId, channelCode);
        SettlementBillDO after = settlementService.getBillDetail(billId);
        return ApprovalExecutionResult.builder()
                .afterValueJson(toJson(snapshot(after)))
                .execResultSummary("返款单 " + after.getBillNo() + " 已放行划款，当前状态=" + after.getStatus())
                .build();
    }

    private Map<String, Object> snapshot(SettlementBillDO b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("billNo", b.getBillNo());
        m.put("orderNo", b.getOrderNo());
        m.put("customerName", b.getCustomerName());
        m.put("amount", b.getAmount());
        m.put("status", b.getStatus());
        m.put("channelCode", b.getChannelCode());
        m.put("channelTxnNo", b.getChannelTxnNo());
        return m;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseMap(String json) {
        try {
            return jsonMapper.readValue(json, Map.class);
        } catch (Exception ex) {
            throw new ServiceException(400, "出款放行载荷 JSON 解析失败: " + ex.getMessage());
        }
    }

    private long asLong(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (v instanceof Number n) {
            return n.longValue();
        }
        if (v instanceof String s && StringUtils.hasText(s)) {
            return Long.parseLong(s.trim());
        }
        return 0L;
    }

    private String asStr(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v == null ? null : String.valueOf(v);
    }

    private String toJson(Object obj) {
        try {
            return jsonMapper.writeValueAsString(obj);
        } catch (Exception ex) {
            return String.valueOf(obj);
        }
    }
}
