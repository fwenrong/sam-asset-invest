package com.sam.invest.ta.service.approval;

import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.system.dal.dataobject.ApprovalRequestDO;
import com.sam.invest.system.enums.ApprovalActionType;
import com.sam.invest.system.service.approval.ApprovalExecutionResult;
import com.sam.invest.system.service.approval.ApprovalPreparedTask;
import com.sam.invest.system.service.approval.ApprovalTaskHandler;
import com.sam.invest.system.service.scope.DataScopeServiceImpl;
import com.sam.invest.ta.dal.dataobject.TaConfirmDO;
import com.sam.invest.ta.dal.mysql.TaConfirmMapper;
import com.sam.invest.ta.service.TaService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * TA 错账冲正与手工调账双人复核处理器（TA_REVERSAL_ADJUST）。
 */
@Component
@RequiredArgsConstructor
public class TaReversalApprovalHandler implements ApprovalTaskHandler {

    private final TaConfirmMapper confirmMapper;
    private final TaService taService;
    private final ProductService productService;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Override
    public String actionType() {
        return ApprovalActionType.TA_REVERSAL_ADJUST;
    }

    @Override
    public ApprovalPreparedTask prepare(String payloadJson, String reason) {
        Map<String, Object> root = parseMap(payloadJson);
        long confirmId = asLong(root, "confirmId");
        if (confirmId > 0) {
            TaConfirmDO orig = confirmMapper.selectById(confirmId);
            if (orig == null) {
                throw new ServiceException(404, "TA 确认记录不存在");
            }
            if (!Integer.valueOf(0).equals(orig.getStatus())) {
                throw new ServiceException(400, "该确认记录已冲正或属于红冲分录");
            }
            ProductDO p = productService.getValidProduct(orig.getProductId());
            Map<String, Object> before = new LinkedHashMap<>();
            before.put("confirmNo", orig.getConfirmNo());
            before.put("orderNo", orig.getOrderNo());
            before.put("customerName", orig.getCustomerName());
            before.put("confirmShares", orig.getConfirmShares());
            before.put("confirmAmount", orig.getConfirmAmount());
            before.put("status", orig.getStatus());
            return ApprovalPreparedTask.builder()
                    .bizKey("REVERSE:" + orig.getId())
                    .bizTitle("TA 错账冲正 " + orig.getConfirmNo() + " / " + orig.getCustomerName())
                    .orgCode(DataScopeServiceImpl.normalizeOrg(p.getOrgCode()))
                    .productType(p.getType())
                    .amountFen(orig.getConfirmAmount() != null ? Math.abs(orig.getConfirmAmount()) : 0L)
                    .normalizedPayloadJson(payloadJson)
                    .beforeValueJson(toJson(before))
                    .build();
        }
        long customerId = asLong(root, "customerId");
        long productId = asLong(root, "productId");
        BigDecimal deltaShares = asDecimal(root, "deltaShares");
        if (customerId <= 0 || productId <= 0 || deltaShares == null || deltaShares.compareTo(BigDecimal.ZERO) == 0) {
            throw new ServiceException(400, "请指定冲正确认ID 或 手工调账客户/产品/份额变动");
        }
        ProductDO p = productService.getValidProduct(productId);
        long amtFen = asLong(root, "deltaAmountFen");
        return ApprovalPreparedTask.builder()
                .bizKey("ADJUST:" + customerId + ":" + productId)
                .bizTitle("TA 手工调账 " + p.getProductCode() + " / 变动份额=" + deltaShares)
                .orgCode(DataScopeServiceImpl.normalizeOrg(p.getOrgCode()))
                .productType(p.getType())
                .amountFen(Math.abs(amtFen))
                .normalizedPayloadJson(payloadJson)
                .beforeValueJson(payloadJson)
                .build();
    }

    @Override
    public ApprovalExecutionResult execute(ApprovalRequestDO request) {
        Map<String, Object> root = parseMap(request.getPayloadJson());
        long confirmId = asLong(root, "confirmId");
        if (confirmId > 0) {
            boolean refundCash = Boolean.parseBoolean(String.valueOf(root.getOrDefault("refundCash", "true")));
            TaConfirmDO red = taService.reverseConfirm(confirmId, request.getReason(), refundCash, request.getCheckerUsername());
            Map<String, Object> after = new LinkedHashMap<>();
            after.put("redFlushConfirmNo", red.getConfirmNo());
            after.put("confirmShares", red.getConfirmShares());
            after.put("confirmAmount", red.getConfirmAmount());
            return ApprovalExecutionResult.builder()
                    .afterValueJson(toJson(after))
                    .execResultSummary("TA 红冲已生效，红冲单号=" + red.getConfirmNo())
                    .build();
        }
        long customerId = asLong(root, "customerId");
        long productId = asLong(root, "productId");
        BigDecimal deltaShares = asDecimal(root, "deltaShares");
        Long deltaAmountFen = root.containsKey("deltaAmountFen") && root.get("deltaAmountFen") != null
                ? asLong(root, "deltaAmountFen") : null;
        BigDecimal nav = asDecimal(root, "nav");
        TaConfirmDO adj = taService.manualAdjustLedger(
                customerId, productId, deltaShares, deltaAmountFen, nav, request.getReason(), request.getCheckerUsername());
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("adjustConfirmNo", adj.getConfirmNo());
        after.put("confirmShares", adj.getConfirmShares());
        after.put("confirmAmount", adj.getConfirmAmount());
        return ApprovalExecutionResult.builder()
                .afterValueJson(toJson(after))
                .execResultSummary("TA 手工调账已生效，调账单号=" + adj.getConfirmNo())
                .build();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseMap(String json) {
        try {
            return jsonMapper.readValue(json, Map.class);
        } catch (Exception ex) {
            throw new ServiceException(400, "TA 冲正/调账载荷 JSON 解析失败: " + ex.getMessage());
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

    private BigDecimal asDecimal(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : new BigDecimal(s);
    }

    private String toJson(Object obj) {
        try {
            return jsonMapper.writeValueAsString(obj);
        } catch (Exception ex) {
            return String.valueOf(obj);
        }
    }
}
