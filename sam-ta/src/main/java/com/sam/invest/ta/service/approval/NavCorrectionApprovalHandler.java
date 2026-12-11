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
import com.sam.invest.ta.dal.dataobject.ProductNavCorrectionDO;
import com.sam.invest.ta.service.TaService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 正式净值更正与关联订单差额重算双人复核处理器（NAV_CORRECTION）。
 */
@Component
@RequiredArgsConstructor
public class NavCorrectionApprovalHandler implements ApprovalTaskHandler {

    private final ProductService productService;
    private final TaService taService;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Override
    public String actionType() {
        return ApprovalActionType.NAV_CORRECTION;
    }

    @Override
    public ApprovalPreparedTask prepare(String payloadJson, String reason) {
        Map<String, Object> root = parseMap(payloadJson);
        long productId = asLong(root, "productId");
        LocalDate navDate = LocalDate.parse(String.valueOf(root.get("navDate")).trim());
        BigDecimal newNav = asDecimal(root, "newNav");
        if (productId <= 0 || newNav == null || newNav.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ServiceException(400, "请填写有效的产品、净值日期与新单位净值");
        }
        ProductDO p = productService.getValidProduct(productId);
        Map<String, Object> preview = taService.previewNavCorrection(productId, navDate, newNav);
        BigDecimal oldNav = preview.get("oldNav") instanceof BigDecimal bd ? bd : new BigDecimal(String.valueOf(preview.get("oldNav")));
        if (oldNav.compareTo(newNav) == 0) {
            throw new ServiceException(400, "新单位净值与当前正式净值一致，无需更正");
        }
        long payoutAbs = preview.get("totalPayoutDeltaFen") instanceof Number n ? Math.abs(n.longValue()) : 0L;
        return ApprovalPreparedTask.builder()
                .bizKey("NAV:" + productId + ":" + navDate)
                .bizTitle("正式净值更正 " + p.getProductCode() + " (" + navDate + ": " + oldNav + " → " + newNav + ")")
                .orgCode(DataScopeServiceImpl.normalizeOrg(p.getOrgCode()))
                .productType(p.getType())
                .amountFen(payoutAbs)
                .normalizedPayloadJson(payloadJson)
                .beforeValueJson(toJson(preview))
                .build();
    }

    @Override
    public ApprovalExecutionResult execute(ApprovalRequestDO request) {
        Map<String, Object> root = parseMap(request.getPayloadJson());
        long productId = asLong(root, "productId");
        LocalDate navDate = LocalDate.parse(String.valueOf(root.get("navDate")).trim());
        BigDecimal newNav = asDecimal(root, "newNav");
        BigDecimal newAccNav = asDecimal(root, "newNavAcc");
        if (newAccNav == null) {
            newAccNav = asDecimal(root, "newAccNav");
        }
        ProductNavCorrectionDO rec = taService.executeNavCorrection(
                productId, navDate, newNav, newAccNav, request.getReason(),
                request.getId(), request.getMakerUsername(), request.getCheckerUsername());

        Map<String, Object> after = new LinkedHashMap<>();
        after.put("correctionNo", rec.getCorrectionNo());
        after.put("productCode", rec.getProductCode());
        after.put("navDate", rec.getNavDate().toString());
        after.put("oldNav", rec.getOldNav());
        after.put("newNav", rec.getNewNav());
        after.put("oldVersion", rec.getOldVersion());
        after.put("newVersion", rec.getNewVersion());
        after.put("affectedOrderCount", rec.getAffectedOrderCount());
        after.put("totalShareDelta", rec.getTotalShareDelta());
        after.put("totalPayoutDeltaFen", rec.getTotalPayoutDeltaFen());
        return ApprovalExecutionResult.builder()
                .afterValueJson(toJson(after))
                .execResultSummary(String.format("净值更正 %s 已生效（v%d→v%d），重算确认单 %d 笔，份额净变动 %s，资金差额 %d 分",
                        rec.getCorrectionNo(), rec.getOldVersion(), rec.getNewVersion(),
                        rec.getAffectedOrderCount(), rec.getTotalShareDelta(), rec.getTotalPayoutDeltaFen()))
                .build();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseMap(String json) {
        try {
            return jsonMapper.readValue(json, Map.class);
        } catch (Exception ex) {
            throw new ServiceException(400, "正式净值更正载荷 JSON 解析失败: " + ex.getMessage());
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
