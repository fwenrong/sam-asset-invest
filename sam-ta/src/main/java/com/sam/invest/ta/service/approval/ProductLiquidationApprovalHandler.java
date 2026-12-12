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
import com.sam.invest.ta.service.TaService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 产品清盘资产结算与资金返还双人复核处理器（PRODUCT_LIQUIDATE）。
 */
@Component
@RequiredArgsConstructor
public class ProductLiquidationApprovalHandler implements ApprovalTaskHandler {

    private final ProductService productService;
    private final TaService taService;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Override
    public String actionType() {
        return ApprovalActionType.PRODUCT_LIQUIDATE;
    }

    @Override
    public ApprovalPreparedTask prepare(String payloadJson, String reason) {
        JsonNode root = parseJson(payloadJson);
        long productId = root.path("productId").asLong(0L);
        if (productId <= 0L) {
            throw new ServiceException(400, "缺少产品 ID");
        }
        ProductDO p = productService.getValidProduct(productId);
        if (!Integer.valueOf(ProductDO.STATUS_LIQUIDATING).equals(p.getStatus())) {
            throw new ServiceException(400, "仅清算中（status=2）的产品可提交清盘结算复核，请先发起清盘冻结");
        }
        String navText = root.path("liquidateNav").asString("");
        BigDecimal liqNav = StringUtils.hasText(navText) ? new BigDecimal(navText.trim()) : null;
        Map<String, Object> preview = taService.previewLiquidation(productId, liqNav);
        long blocking = ((Number) preview.getOrDefault("blockingOrderCount", 0)).longValue();
        if (blocking > 0) {
            throw new ServiceException(409, "产品尚有 " + blocking + " 笔在途未完结订单，请先确认或撤单后再提交清盘复核");
        }
        long estPayoutFen = ((Number) preview.getOrDefault("estimatedPayoutFen", 0L)).longValue();

        return ApprovalPreparedTask.builder()
                .bizKey("PRODUCT_LIQUIDATE:" + productId)
                .bizTitle("产品清盘结算：" + p.getProductCode() + " " + p.getName())
                .orgCode(DataScopeServiceImpl.normalizeOrg(p.getOrgCode()))
                .productType(p.getType())
                .amountFen(estPayoutFen)
                .normalizedPayloadJson(payloadJson)
                .beforeValueJson(toJson(preview))
                .build();
    }

    @Override
    public ApprovalExecutionResult execute(ApprovalRequestDO request) {
        JsonNode root = parseJson(request.getPayloadJson());
        long productId = root.path("productId").asLong(0L);
        String dateText = root.path("liquidateDate").asString("");
        LocalDate liquidateDate = StringUtils.hasText(dateText) ? LocalDate.parse(dateText.trim()) : null;
        String navText = root.path("liquidateNav").asString("");
        BigDecimal liqNav = StringUtils.hasText(navText) ? new BigDecimal(navText.trim()) : null;

        Map<String, Object> res = taService.executeLiquidation(
                productId, liquidateDate, liqNav, request.getId(),
                request.getMakerUsername(), request.getCheckerUsername());

        Map<String, Object> after = new LinkedHashMap<>(res);
        after.put("approvalRequestId", request.getId());
        return ApprovalExecutionResult.builder()
                .afterValueJson(toJson(after))
                .execResultSummary("产品清盘完成：" + res.get("settledHolders") + " 户份额归零，生成返款合计 "
                        + res.get("totalPayoutFen") + " 分，产品新状态=" + res.get("newStatus"))
                .build();
    }

    private JsonNode parseJson(String json) {
        try {
            return jsonMapper.readTree(json);
        } catch (Exception ex) {
            throw new ServiceException(400, "清盘复核载荷 JSON 无效");
        }
    }

    private String toJson(Object obj) {
        try {
            return jsonMapper.writeValueAsString(obj);
        } catch (Exception ex) {
            return "{}";
        }
    }
}
