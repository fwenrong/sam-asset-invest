package com.sam.invest.exchange.controller.vo;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
public class ExchangeSecuritySaveReqVO {

    private Long id;

    @NotBlank(message = "交易所不能为空")
    private String exchange;

    @NotBlank(message = "证券代码不能为空")
    private String securityCode;

    @NotBlank(message = "证券简称不能为空")
    private String securityName;

    @NotBlank(message = "证券类别不能为空")
    private String securityType;

    private String board = "MAIN";
    private String currency = "CNY";
    private Integer settlementCycle = 1;

    @NotNull(message = "涨跌幅限制不能为空")
    @DecimalMin(value = "0", message = "涨跌幅限制不能为负")
    private BigDecimal priceLimitPct;

    @DecimalMin(value = "0", message = "价格笼子比例不能为负")
    private BigDecimal priceCagePct = new BigDecimal("0.0200");

    @NotNull(message = "最小变动价位不能为空")
    @DecimalMin(value = "0.0001", message = "最小变动价位必须大于 0")
    private BigDecimal tickSize;

    @NotNull(message = "买入最小申报单位不能为空")
    @Min(value = 1, message = "买入最小申报单位必须大于 0")
    private Integer buyLotSize;

    @NotNull(message = "卖出最小递增单位不能为空")
    @Min(value = 1, message = "卖出最小递增单位必须大于 0")
    private Integer sellLotSize;

    @Min(value = 1, message = "单笔最大申报数量必须大于 0")
    private Integer maxSingleQty = 1000000;

    @NotNull(message = "昨收盘参考价不能为空")
    @DecimalMin(value = "0.0001", message = "昨收盘参考价必须大于 0")
    private BigDecimal prevClose;

    private Integer status = 0;
    private LocalDate listDate;
    private String orgCode;
    private String bookCode;
    private String remark;
}
