package com.sam.invest.dividend.service.approval;

import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.dividend.dal.dataobject.DividendPlanDO;
import com.sam.invest.dividend.dal.mysql.DividendPlanMapper;
import com.sam.invest.dividend.service.DividendService;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.service.ProductService;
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
 * 大额分红派息发放双人复核处理器（DIVIDEND_LARGE_PAY）。
 */
@Component
@RequiredArgsConstructor
public class DividendPayApprovalHandler implements ApprovalTaskHandler {

    private final DividendPlanMapper planMapper;
    private final DividendService dividendService;
    private final ProductService productService;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Override
    public String actionType() {
        return ApprovalActionType.DIVIDEND_LARGE_PAY;
    }

    @Override
    public ApprovalPreparedTask prepare(String payloadJson, String reason) {
        Map<String, Object> root = parseMap(payloadJson);
        long planId = asLong(root, "planId");
        DividendPlanDO plan = planMapper.selectById(planId);
        if (plan == null) {
            throw new ServiceException(404, "分红方案不存在");
        }
        if (!"GENERATED".equals(plan.getStatus())) {
            throw new ServiceException(400, "仅已生成明细（GENERATED）的分红方案可提交派息复核");
        }
        ProductDO p = productService.getValidProduct(plan.getProductId());
        return ApprovalPreparedTask.builder()
                .bizKey("DIVIDEND:" + plan.getId())
                .bizTitle("分红发放 " + plan.getPlanNo() + " / " + plan.getProductName())
                .orgCode(DataScopeServiceImpl.normalizeOrg(p.getOrgCode()))
                .productType(p.getType())
                .amountFen(plan.getTotalAmount() != null ? plan.getTotalAmount() : 0L)
                .normalizedPayloadJson(payloadJson)
                .beforeValueJson(toJson(snapshot(plan)))
                .build();
    }

    @Override
    public ApprovalExecutionResult execute(ApprovalRequestDO request) {
        Map<String, Object> root = parseMap(request.getPayloadJson());
        long planId = asLong(root, "planId");
        dividendService.pay(planId);
        DividendPlanDO after = planMapper.selectById(planId);
        return ApprovalExecutionResult.builder()
                .afterValueJson(toJson(snapshot(after)))
                .execResultSummary("分红方案 " + after.getPlanNo() + " 已双人复核发放完成，状态=" + after.getStatus())
                .build();
    }

    private Map<String, Object> snapshot(DividendPlanDO plan) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("planNo", plan.getPlanNo());
        m.put("productCode", plan.getProductCode());
        m.put("totalAmount", plan.getTotalAmount());
        m.put("status", plan.getStatus());
        return m;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseMap(String json) {
        try {
            return jsonMapper.readValue(json, Map.class);
        } catch (Exception ex) {
            throw new ServiceException(400, "分红复核载荷 JSON 解析失败: " + ex.getMessage());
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

    private String toJson(Object obj) {
        try {
            return jsonMapper.writeValueAsString(obj);
        } catch (Exception ex) {
            return String.valueOf(obj);
        }
    }
}
