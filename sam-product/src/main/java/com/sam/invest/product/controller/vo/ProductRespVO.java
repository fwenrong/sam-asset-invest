package com.sam.invest.product.controller.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Data
public class ProductRespVO {

    private Long id;
    private String productCode;
    private String name;
    private String shortName;
    private Integer type;
    private String riskLevel;
    private BigDecimal nav;
    private BigDecimal navAcc;
    private LocalDate navDate;
    /** 日涨跌幅（较前一净值日，%）；列表展示用 */
    private BigDecimal navChangePct;
    /** 产品规模（分） */
    private Long scale;
    private String manager;
    private String custodian;
    private BigDecimal feePurchase;
    private BigDecimal feeRedeem;
    private BigDecimal feeManagement;
    private LocalDate estDate;
    private Integer status;
    private String remark;
    private LocalDateTime createTime;

    private List<NavPoint> navHistory;

    @Data
    public static class NavPoint {
        private String navDate;
        private BigDecimal nav;
        private BigDecimal navAcc;
    }
}
