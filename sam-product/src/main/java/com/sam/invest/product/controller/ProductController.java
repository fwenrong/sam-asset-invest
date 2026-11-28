package com.sam.invest.product.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.product.controller.vo.NavSaveReqVO;
import com.sam.invest.product.controller.vo.ProductPageReqVO;
import com.sam.invest.product.controller.vo.ProductRespVO;
import com.sam.invest.product.controller.vo.ProductSaveReqVO;
import com.sam.invest.product.controller.vo.ProductStatusReqVO;
import com.sam.invest.product.nav.NavSyncService;
import com.sam.invest.product.service.ProductService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@Tag(name = "产品管理")
@RestController
@RequestMapping("/product")
@RequiredArgsConstructor
public class ProductController {

    private final ProductService productService;
    private final NavSyncService navSyncService;

    @Operation(summary = "产品分页")
    @SaCheckPermission("product:query")
    @GetMapping("/page")
    public CommonResult<PageResult<ProductRespVO>> getProductPage(@Valid ProductPageReqVO pageReqVO) {
        return CommonResult.success(productService.getProductPage(pageReqVO));
    }

    @Operation(summary = "产品详情（含净值历史）")
    @SaCheckPermission("product:query")
    @GetMapping("/detail")
    public CommonResult<ProductRespVO> getProductDetail(@RequestParam("id") Long id) {
        return CommonResult.success(productService.getProductDetail(id));
    }

    @Operation(summary = "产品列表（按 ID，供交易下单选择）")
    @SaCheckPermission("product:query")
    @GetMapping("/list-by-ids")
    public CommonResult<List<ProductRespVO>> getProductListByIds(@RequestParam("ids") List<Long> ids) {
        return CommonResult.success(productService.getProductListByIds(ids).stream().map(p -> {
            ProductRespVO vo = new ProductRespVO();
            vo.setId(p.getId());
            vo.setProductCode(p.getProductCode());
            vo.setName(p.getName());
            vo.setShortName(p.getShortName());
            vo.setType(p.getType());
            vo.setRiskLevel(p.getRiskLevel());
            vo.setNav(p.getNav());
            vo.setStatus(p.getStatus());
            vo.setFeePurchase(p.getFeePurchase());
            vo.setFeeRedeem(p.getFeeRedeem());
            return vo;
        }).toList());
    }

    @Operation(summary = "新建产品")
    @SaCheckPermission("product:save")
    @PostMapping("/create")
    public CommonResult<Long> createProduct(@Valid @RequestBody ProductSaveReqVO reqVO) {
        return CommonResult.success(productService.createProduct(reqVO));
    }

    @Operation(summary = "更新产品")
    @SaCheckPermission("product:save")
    @PutMapping("/update")
    public CommonResult<Void> updateProduct(@Valid @RequestBody ProductSaveReqVO reqVO) {
        productService.updateProduct(reqVO);
        return CommonResult.success();
    }

    @Operation(summary = "暂停 / 恢复申购")
    @SaCheckPermission("product:save")
    @PutMapping("/status")
    public CommonResult<Void> updateStatus(@Valid @RequestBody ProductStatusReqVO reqVO) {
        productService.updateStatus(reqVO.getId(), reqVO.getStatus());
        return CommonResult.success();
    }

    @Operation(summary = "录入净值")
    @SaCheckPermission("product:nav")
    @PostMapping("/nav")
    public CommonResult<Void> addNav(@Valid @RequestBody NavSaveReqVO reqVO) {
        productService.addNav(reqVO);
        return CommonResult.success();
    }

    @Operation(summary = "净值同步（从数据源拉取最新净值，productId 为空同步全部）")
    @SaCheckPermission("product:nav")
    @PostMapping("/nav/sync")
    public CommonResult<Map<String, Object>> syncNav(
            @RequestParam(value = "productId", required = false) Long productId) {
        return CommonResult.success(navSyncService.sync(productId));
    }
}
