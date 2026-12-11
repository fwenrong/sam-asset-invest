package com.sam.invest.settlement.service.approval;

import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.settlement.dal.dataobject.BankStatementReconcileDO;
import com.sam.invest.settlement.dal.mysql.BankStatementReconcileMapper;
import com.sam.invest.settlement.service.BankReconcileService;
import com.sam.invest.system.dal.dataobject.ApprovalRequestDO;
import com.sam.invest.system.enums.ApprovalActionType;
import com.sam.invest.system.service.approval.ApprovalExecutionResult;
import com.sam.invest.system.service.approval.ApprovalPreparedTask;
import com.sam.invest.system.service.approval.ApprovalTaskHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 银行未达账/错账人工认领核销双人复核处理器（MANUAL_ARRIVAL_RESOLVE）。
 */
@Component
@RequiredArgsConstructor
public class ManualResolveApprovalHandler implements ApprovalTaskHandler {

    private final BankReconcileService reconcileService;
    private final BankStatementReconcileMapper reconcileMapper;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Override
    public String actionType() {
        return ApprovalActionType.MANUAL_ARRIVAL_RESOLVE;
    }

    @Override
    public ApprovalPreparedTask prepare(String payloadJson, String reason) {
        Map<String, Object> root = parseMap(payloadJson);
        long reconcileId = asLong(root, "reconcileId");
        BankStatementReconcileDO rec = reconcileMapper.selectById(reconcileId);
        if (rec == null) {
            throw new ServiceException(404, "对账勾兑记录不存在");
        }
        if (Integer.valueOf(1).equals(rec.getResolved())) {
            throw new ServiceException(400, "该对账差异已核销平账");
        }
        long amt = rec.getBankAmount() != null ? Math.abs(rec.getBankAmount())
                : (rec.getBillAmount() != null ? Math.abs(rec.getBillAmount()) : 0L);
        Map<String, Object> before = snapshot(rec);
        return ApprovalPreparedTask.builder()
                .bizKey("RECONCILE:" + reconcileId)
                .bizTitle("人工核销银行对账差异 " + rec.getBatchNo() + " / " + rec.getMatchStatus())
                .orgCode("HQ")
                .amountFen(amt)
                .normalizedPayloadJson(payloadJson)
                .beforeValueJson(toJson(before))
                .build();
    }

    @Override
    public ApprovalExecutionResult execute(ApprovalRequestDO request) {
        Map<String, Object> root = parseMap(request.getPayloadJson());
        long reconcileId = asLong(root, "reconcileId");
        long billIdVal = asLong(root, "billId");
        Long billId = billIdVal > 0 ? billIdVal : null;
        String remark = asStr(root, "remark");
        if (!StringUtils.hasText(remark)) {
            remark = request.getReason();
        }
        BankStatementReconcileDO updated = reconcileService.resolve(
                reconcileId, billId, remark, request.getCheckerUsername());
        return ApprovalExecutionResult.builder()
                .afterValueJson(toJson(snapshot(updated)))
                .execResultSummary("对账差异 #" + reconcileId + " 已双人复核平账，匹配状态=" + updated.getMatchStatus())
                .build();
    }

    private Map<String, Object> snapshot(BankStatementReconcileDO r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("batchNo", r.getBatchNo());
        m.put("matchStatus", r.getMatchStatus());
        m.put("resolved", r.getResolved());
        m.put("billId", r.getBillId());
        m.put("billNo", r.getBillNo());
        m.put("bankAmount", r.getBankAmount());
        m.put("billAmount", r.getBillAmount());
        return m;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseMap(String json) {
        try {
            return jsonMapper.readValue(json, Map.class);
        } catch (Exception ex) {
            throw new ServiceException(400, "人工核销载荷 JSON 解析失败: " + ex.getMessage());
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
