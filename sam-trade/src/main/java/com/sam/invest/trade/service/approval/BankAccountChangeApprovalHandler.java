package com.sam.invest.trade.service.approval;

import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.customer.controller.vo.CustomerRespVO;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.service.CustomerService;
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
 * 客户/产品银行账户变更双人复核处理器（位于 sam-trade，聚合客户与产品双服务，避免模块反向依赖）。
 */
@Component
@RequiredArgsConstructor
public class BankAccountChangeApprovalHandler implements ApprovalTaskHandler {

    private final CustomerService customerService;
    private final ProductService productService;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Override
    public String actionType() {
        return ApprovalActionType.BANK_ACCOUNT_CHANGE;
    }

    @Override
    public ApprovalPreparedTask prepare(String payloadJson, String reason) {
        Map<String, Object> root = parseMap(payloadJson);
        String targetType = resolveTargetType(root);
        if ("PRODUCT".equals(targetType)) {
            long productId = asLong(root, "productId");
            ProductDO p = productService.getValidProduct(productId);
            Map<String, Object> before = new LinkedHashMap<>();
            before.put("productCode", p.getProductCode());
            before.put("raiseBankName", p.getRaiseBankName());
            before.put("raiseBankAccountNo", p.getRaiseBankAccountNo());
            before.put("raiseBankNo", p.getRaiseBankNo());
            before.put("productBankName", p.getProductBankName());
            before.put("productBankAccountNo", p.getProductBankAccountNo());
            before.put("productBankNo", p.getProductBankNo());
            return ApprovalPreparedTask.builder()
                    .bizKey("PRODUCT:" + productId)
                    .bizTitle("变更产品账户 " + p.getProductCode() + " " + p.getName())
                    .orgCode(DataScopeServiceImpl.normalizeOrg(p.getOrgCode()))
                    .productType(p.getType())
                    .amountFen(0L)
                    .normalizedPayloadJson(payloadJson)
                    .beforeValueJson(toJson(before))
                    .build();
        } else if ("CUSTOMER".equals(targetType)) {
            long customerId = asLong(root, "customerId");
            CustomerDO c = customerService.getValidCustomer(customerId);
            CustomerRespVO detail = customerService.getCustomerDetail(customerId);
            return ApprovalPreparedTask.builder()
                    .bizKey("CUSTOMER:" + customerId + ":" + asLong(root, "fundAccountId"))
                    .bizTitle("变更客户银行账户 " + c.getCustomerNo() + " " + c.getName())
                    .orgCode(DataScopeServiceImpl.normalizeOrg(c.getOrgCode()))
                    .amountFen(0L)
                    .normalizedPayloadJson(payloadJson)
                    .beforeValueJson(toJson(detail.getFundAccounts()))
                    .build();
        }
        throw new ServiceException(400, "未知账户变更目标类型: " + targetType);
    }

    @Override
    public ApprovalExecutionResult execute(ApprovalRequestDO request) {
        Map<String, Object> root = parseMap(request.getPayloadJson());
        String targetType = resolveTargetType(root);
        if ("PRODUCT".equals(targetType)) {
            long productId = asLong(root, "productId");
            productService.updateProductBankAccounts(
                    productId,
                    asStr(root, "raiseBankName"),
                    asStr(root, "raiseBankAccountNo"),
                    asStr(root, "raiseBankAccountName"),
                    asStr(root, "raiseBankNo"),
                    asStr(root, "productBankName"),
                    asStr(root, "productBankAccountNo"),
                    asStr(root, "productBankAccountName"),
                    asStr(root, "productBankNo"));
            ProductDO after = productService.getValidProduct(productId);
            Map<String, Object> afterMap = new LinkedHashMap<>();
            afterMap.put("productCode", after.getProductCode());
            afterMap.put("raiseBankName", after.getRaiseBankName());
            afterMap.put("raiseBankAccountNo", after.getRaiseBankAccountNo());
            afterMap.put("raiseBankNo", after.getRaiseBankNo());
            afterMap.put("productBankName", after.getProductBankName());
            afterMap.put("productBankAccountNo", after.getProductBankAccountNo());
            afterMap.put("productBankNo", after.getProductBankNo());
            return ApprovalExecutionResult.builder()
                    .afterValueJson(toJson(afterMap))
                    .execResultSummary("产品银行账户已变更生效：" + after.getProductCode())
                    .build();
        }
        long customerId = asLong(root, "customerId");
        long accIdVal = asLong(root, "fundAccountId");
        Long fundAccountId = accIdVal > 0 ? accIdVal : null;
        customerService.updateCustomerBankAccount(
                customerId,
                fundAccountId,
                asStr(root, "bankName"),
                asStr(root, "bankNo"),
                asStr(root, "bankAccountNo"),
                asStr(root, "bankAccountName"));
        CustomerRespVO detail = customerService.getCustomerDetail(customerId);
        return ApprovalExecutionResult.builder()
                .afterValueJson(toJson(detail.getFundAccounts()))
                .execResultSummary("客户银行账户已变更生效（待四要素重新核验）")
                .build();
    }

    private String resolveTargetType(Map<String, Object> root) {
        String targetType = asStr(root, "targetType");
        if (!StringUtils.hasText(targetType)) {
            targetType = asLong(root, "productId") > 0 ? "PRODUCT" : "CUSTOMER";
        }
        return targetType.trim().toUpperCase();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseMap(String json) {
        try {
            return jsonMapper.readValue(json, Map.class);
        } catch (Exception ex) {
            throw new ServiceException(400, "账户变更载荷 JSON 解析失败: " + ex.getMessage());
        }
    }

    private long asLong(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (v instanceof Number n) {
            return n.longValue();
        }
        if (v instanceof String s && StringUtils.hasText(s)) {
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException ignored) {
            }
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
