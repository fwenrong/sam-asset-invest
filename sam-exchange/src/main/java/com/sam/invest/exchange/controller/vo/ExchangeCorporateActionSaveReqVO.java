package com.sam.invest.exchange.controller.vo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
public class ExchangeCorporateActionSaveReqVO {

    @NotBlank(message = "交易所不能为空")
    private String exchange;

    @NotBlank(message = "证券代码不能为空")
    private String securityCode;

    /** DIVIDEND / BONUS_SHARE / RIGHTS_ISSUE */
    @NotBlank(message = "公司行动类型不能为空")
    private String actionType;

    @NotNull(message = "股权登记日不能为空")
    private LocalDate recordDate;

    @NotNull(message = "除权除息日不能为空")
    private LocalDate exDate;

    private BigDecimal cashDivPer10 = BigDecimal.ZERO;
    private BigDecimal bonusRatioPer10 = BigDecimal.ZERO;
    private BigDecimal rightsRatioPer10 = BigDecimal.ZERO;
    private BigDecimal rightsPrice = BigDecimal.ZERO;

    /** LT_1M / 1M_1Y / GT_1Y */
    private String holdingDaysBucket = "1M_1Y";

    private String remark;
}
