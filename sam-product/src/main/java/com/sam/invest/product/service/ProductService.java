package com.sam.invest.product.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.product.controller.vo.NavSaveReqVO;
import com.sam.invest.product.controller.vo.ProductPageReqVO;
import com.sam.invest.product.controller.vo.ProductRespVO;
import com.sam.invest.product.controller.vo.ProductSaveReqVO;
import com.sam.invest.product.dal.dataobject.ProductDO;

import java.util.List;

/**
 * 产品服务。
 */
public interface ProductService {

    PageResult<ProductRespVO> getProductPage(ProductPageReqVO pageReqVO);

    /** 产品详情（含净值历史） */
    ProductRespVO getProductDetail(Long id);

    /** 供其他模块按 ID 批量取产品（下单选择等） */
    List<ProductDO> getProductListByIds(List<Long> ids);

    ProductDO getValidProduct(Long id);

    Long createProduct(ProductSaveReqVO reqVO);

    void updateProduct(ProductSaveReqVO reqVO);

    /** 0-恢复申购 1-暂停申购 2-清算中 */
    void updateStatus(Long id, Integer status);

    /** 录入净值：写 product_nav 并回写 product 最新净值 */
    void addNav(NavSaveReqVO reqVO);

    /** 查询指定日期（含）及之前的最新净值（缺省回退产品当前最新净值） */
    java.math.BigDecimal getNavOnOrBefore(Long productId, java.time.LocalDate navDate);
}
