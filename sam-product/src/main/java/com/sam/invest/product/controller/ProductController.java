package com.sam.invest.product.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.product.controller.vo.NavSaveReqVO;
import com.sam.invest.product.controller.vo.ProductFeeTierVO;
import com.sam.invest.product.controller.vo.ProductPageReqVO;
import com.sam.invest.product.controller.vo.ProductRespVO;
import com.sam.invest.product.controller.vo.ProductRulesSaveReqVO;
import com.sam.invest.product.controller.vo.ProductSaveReqVO;
import com.sam.invest.product.controller.vo.ProductStatusReqVO;
import com.sam.invest.product.nav.NavSyncService;
import com.sam.invest.product.service.NavCorrectionPort;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.system.controller.approval.vo.ApprovalSubmitReqVO;
import com.sam.invest.system.dal.dataobject.ApprovalRequestDO;
import com.sam.invest.system.enums.ApprovalActionType;
import com.sam.invest.system.service.ApprovalService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.format.annotation.DateTimeFormat;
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
    private final ApprovalService approvalService;
    private final ObjectProvider<NavCorrectionPort> navCorrectionPortProvider;
    private final tools.jackson.databind.json.JsonMapper jsonMapper = tools.jackson.databind.json.JsonMapper.builder().build();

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
            vo.setForbidMismatch(p.getForbidMismatch());
            vo.setCoolingPeriodHours(p.getCoolingPeriodHours());
            vo.setNav(p.getNav());
            vo.setStatus(p.getStatus());
            vo.setQuickRedeemEnabled(p.getQuickRedeemEnabled());
            vo.setQuickRedeemDailyLimit(p.getQuickRedeemDailyLimit());
            vo.setQuickRedeemAdvanceBalance(p.getQuickRedeemAdvanceBalance());
            vo.setHugeRedeemEnabled(p.getHugeRedeemEnabled());
            vo.setHugeRedeemThreshold(p.getHugeRedeemThreshold());
            vo.setHugeRedeemPolicy(p.getHugeRedeemPolicy());
            vo.setClosedEndDate(p.getClosedEndDate());
            vo.setRaiseStartDate(p.getRaiseStartDate());
            vo.setRaiseEndDate(p.getRaiseEndDate());
            vo.setMinEstablishAmount(p.getMinEstablishAmount());
            vo.setMinEstablishHolders(p.getMinEstablishHolders());
            vo.setFeePurchase(p.getFeePurchase());
            vo.setFeeRedeem(p.getFeeRedeem());
            vo.setMinPurchaseAmount(p.getMinPurchaseAmount());
            vo.setMinAddPurchaseAmount(p.getMinAddPurchaseAmount());
            vo.setMaxSinglePurchaseAmount(p.getMaxSinglePurchaseAmount());
            vo.setDailyPurchaseLimit(p.getDailyPurchaseLimit());
            vo.setMaxHoldingAmount(p.getMaxHoldingAmount());
            vo.setMinRedeemShares(p.getMinRedeemShares());
            vo.setMinHoldingShares(p.getMinHoldingShares());
            return vo;
        }).toList());
    }

    @Operation(summary = "新建产品")
    @SaCheckPermission("product:save")
    @OperLog(module = "产品管理", operation = "新建产品")
    @PostMapping("/create")
    public CommonResult<Long> createProduct(@Valid @RequestBody ProductSaveReqVO reqVO) {
        return CommonResult.success(productService.createProduct(reqVO));
    }

    @Operation(summary = "更新产品")
    @SaCheckPermission("product:save")
    @OperLog(module = "产品管理", operation = "更新产品")
    @PutMapping("/update")
    public CommonResult<Void> updateProduct(@Valid @RequestBody ProductSaveReqVO reqVO) {
        productService.updateProduct(reqVO);
        return CommonResult.success();
    }

    @Operation(summary = "暂停 / 恢复申购")
    @SaCheckPermission("product:save")
    @OperLog(module = "产品管理", operation = "切换申购状态")
    @PutMapping("/status")
    public CommonResult<Void> updateStatus(@Valid @RequestBody ProductStatusReqVO reqVO) {
        productService.updateStatus(reqVO.getId(), reqVO.getStatus());
        return CommonResult.success();
    }

    @Operation(summary = "录入净值")
    @SaCheckPermission("product:nav")
    @OperLog(module = "产品管理", operation = "录入净值")
    @PostMapping("/nav")
    public CommonResult<Void> addNav(@Valid @RequestBody NavSaveReqVO reqVO) {
        productService.addNav(reqVO);
        return CommonResult.success();
    }

    @Operation(summary = "查询产品阶梯费率与惩罚性赎回费率")
    @SaCheckPermission("product:query")
    @GetMapping("/fee-tiers")
    public CommonResult<List<ProductFeeTierVO>> listFeeTiers(
            @RequestParam("productId") Long productId,
            @RequestParam(value = "bizType", required = false) Integer bizType) {
        return CommonResult.success(productService.listFeeTiers(productId, bizType));
    }

    @Operation(summary = "保存产品交易限额、持仓规则与阶梯费率")
    @SaCheckPermission("product:save")
    @OperLog(module = "产品管理", operation = "配置产品交易规则与费率")
    @PutMapping("/rules")
    public CommonResult<Void> saveRules(@Valid @RequestBody ProductRulesSaveReqVO reqVO) {
        productService.saveRules(reqVO);
        return CommonResult.success();
    }

    @Operation(summary = "净值同步（从多渠道数据源拉取最新净值，支持指定产品与指定渠道）")
    @SaCheckPermission("product:nav")
    @OperLog(module = "产品管理", operation = "同步净值")
    @PostMapping("/nav/sync")
    public CommonResult<Map<String, Object>> syncNav(
            @RequestParam(value = "productId", required = false) Long productId,
            @RequestParam(value = "channel", required = false) String channel) {
        return CommonResult.success(navSyncService.sync(productId, channel));
    }

    @Operation(summary = "查询净值行情数据源渠道及健康状态")
    @SaCheckPermission("product:query")
    @GetMapping("/nav/channels")
    public CommonResult<Map<String, Object>> getNavChannels() {
        return CommonResult.success(navSyncService.getChannelsOverview());
    }

    @Operation(summary = "动态调整净值同步渠道优先级与兜底策略")
    @SaCheckPermission("product:save")
    @OperLog(module = "产品管理", operation = "配置净值同步渠道")
    @PutMapping("/nav/channels/config")
    public CommonResult<Map<String, Object>> updateNavChannelConfig(@RequestBody Map<String, Object> body) {
        String provider = body.get("provider") != null ? String.valueOf(body.get("provider")) : null;
        @SuppressWarnings("unchecked")
        List<String> channels = body.get("channels") instanceof List<?> raw
                ? raw.stream().map(String::valueOf).toList() : null;
        Boolean fallbackToMock = body.get("fallbackToMock") instanceof Boolean b ? b : null;
        Boolean vfEnabled = body.get("valuationFileEnabled") instanceof Boolean b ? b : null;
        String vfLocation = body.get("valuationFileLocation") != null ? String.valueOf(body.get("valuationFileLocation")) : null;
        return CommonResult.success(navSyncService.updateChannelConfig(provider, channels, fallbackToMock, vfEnabled, vfLocation));
    }

    @Operation(summary = "正式净值更正试算预览（受影响订单数与估算份额/金额差额）")
    @SaCheckPermission("product:nav:correct")
    @GetMapping("/nav/correct/preview")
    public CommonResult<Map<String, Object>> previewNavCorrection(
            @RequestParam("productId") Long productId,
            @RequestParam("navDate") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) java.time.LocalDate navDate,
            @RequestParam("newNav") java.math.BigDecimal newNav) {
        NavCorrectionPort port = navCorrectionPortProvider.getIfAvailable();
        if (port == null) {
            return CommonResult.success(Map.of("affectedOrderCount", 0));
        }
        return CommonResult.success(port.previewNavCorrection(productId, navDate, newNav));
    }

    @Operation(summary = "发起正式净值更正申请（强制进入双人复核工作流）")
    @SaCheckPermission("product:nav:correct")
    @OperLog(module = "产品管理", operation = "提交正式净值更正")
    @PostMapping("/nav/correct")
    public CommonResult<ApprovalRequestDO> submitNavCorrection(@RequestBody Map<String, Object> body) {
        ApprovalSubmitReqVO req = new ApprovalSubmitReqVO();
        req.setActionType(ApprovalActionType.NAV_CORRECTION);
        req.setReason(body.get("reason") != null ? String.valueOf(body.get("reason")) : "");
        try {
            req.setPayloadJson(jsonMapper.writeValueAsString(body));
        } catch (Exception ex) {
            throw new com.sam.invest.common.exception.ServiceException(400, "请求参数序列化失败");
        }
        return CommonResult.success(approvalService.submit(req));
    }

    @Operation(summary = "正式净值更正与差额重算台账分页")
    @SaCheckPermission("product:query")
    @GetMapping("/nav/corrections")
    public CommonResult<PageResult<?>> getNavCorrections(
            @RequestParam(value = "productId", required = false) Long productId,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        NavCorrectionPort port = navCorrectionPortProvider.getIfAvailable();
        if (port == null) {
            return CommonResult.success(PageResult.of(0L, List.of()));
        }
        return CommonResult.success(port.getNavCorrectionPage(productId, pageNo, pageSize));
    }
}
