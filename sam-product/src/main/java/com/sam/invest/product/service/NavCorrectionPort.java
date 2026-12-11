package com.sam.invest.product.service;

import com.sam.invest.common.pojo.PageResult;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

/**
 * 正式净值更正与关联订单试算端口（由 sam-ta 实现并注入，保持 product → ta 零反向依赖）。
 */
public interface NavCorrectionPort {

    Map<String, Object> previewNavCorrection(Long productId, LocalDate navDate, BigDecimal newNav);

    PageResult<?> getNavCorrectionPage(Long productId, int pageNo, int pageSize);
}
