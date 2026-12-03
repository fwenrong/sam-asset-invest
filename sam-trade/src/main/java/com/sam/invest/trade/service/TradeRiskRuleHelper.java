package com.sam.invest.trade.service;

import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.trade.enums.ErrorCodeConstants;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * 客户适当性风险等级校验公共组件（供申购下单、基金转换、定投计划统一复用，杜绝规则漂移）。
 */
@Component
public class TradeRiskRuleHelper {

    private static final long EXPIRING_WARN_DAYS = 30L;

    public int parseRiskRank(String riskLevel) {
        if (!StringUtils.hasText(riskLevel) || riskLevel.length() < 2) {
            return 2;
        }
        try {
            return Integer.parseInt(riskLevel.substring(1));
        } catch (NumberFormatException ex) {
            return 2;
        }
    }

    public RiskCheckOutcome evaluateSuitability(CustomerDO customer, ProductDO targetProduct, boolean confirmMismatch) {
        LocalDate today = LocalDate.now();
        if (customer.getRiskExpireDate() != null && customer.getRiskExpireDate().isBefore(today)) {
            String msg = "客户风险测评已于 " + customer.getRiskExpireDate() + " 到期，请重新测评后再申购/转入";
            return new RiskCheckOutcome("EXPIRED", msg, ErrorCodeConstants.RISK_ASSESS_EXPIRED.exception(msg));
        }
        String expiringSuffix = "";
        if (customer.getRiskExpireDate() != null) {
            long daysLeft = ChronoUnit.DAYS.between(today, customer.getRiskExpireDate());
            if (daysLeft >= 0 && daysLeft <= EXPIRING_WARN_DAYS) {
                expiringSuffix = "（提醒：风险测评将于 " + customer.getRiskExpireDate() + " 到期）";
            }
        }
        boolean isPro = Integer.valueOf(1).equals(customer.getProfessionalInvestor());
        int cRank = parseRiskRank(customer.getRiskLevel());
        int pRank = parseRiskRank(targetProduct.getRiskLevel());
        if (cRank < pRank) {
            // 普通投资者受产品 forbidMismatch=1 及 R1 保守型硬拦截限制；专业投资者可经签署风险确认后跨级配置
            boolean strict = !isPro && (Integer.valueOf(1).equals(targetProduct.getForbidMismatch())
                    || "R1".equalsIgnoreCase(customer.getRiskLevel()));
            if (strict) {
                String msg = "风险等级不匹配：客户为 " + customer.getRiskLevel()
                        + "，低于产品风险等级 " + targetProduct.getRiskLevel() + "，禁止申购/转入" + expiringSuffix;
                return new RiskCheckOutcome("MISMATCH_BLOCKED", msg, ErrorCodeConstants.RISK_MISMATCH.exception(msg));
            }
            String msg = (isPro ? "专业投资者风险提示：" : "")
                    + "客户风险等级(" + customer.getRiskLevel()
                    + ")低于产品风险等级(" + targetProduct.getRiskLevel() + ")，需客户签署风险确认" + expiringSuffix;
            ServiceException ex = confirmMismatch ? null
                    : ErrorCodeConstants.RISK_MISMATCH.exception(msg + "，请勾选确认后提交");
            return new RiskCheckOutcome("MISMATCH_CONFIRMABLE", msg, ex);
        }
        String prefix = isPro ? "专业投资者适当性匹配" : "适当性匹配";
        return new RiskCheckOutcome(
                "MATCH",
                prefix + "（" + customer.getRiskLevel() + " ≥ " + targetProduct.getRiskLevel() + "）" + expiringSuffix,
                null);
    }

    public record RiskCheckOutcome(String status, String message, ServiceException exception) {
    }
}
