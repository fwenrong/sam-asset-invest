package com.sam.invest.product.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.product.controller.vo.NavSaveReqVO;
import com.sam.invest.product.controller.vo.ProductFeeTierVO;
import com.sam.invest.product.controller.vo.ProductPageReqVO;
import com.sam.invest.product.controller.vo.ProductRespVO;
import com.sam.invest.product.controller.vo.ProductRulesSaveReqVO;
import com.sam.invest.product.controller.vo.ProductSaveReqVO;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.dal.dataobject.ProductFeeTierDO;
import com.sam.invest.product.dal.dataobject.ProductNavDO;
import com.sam.invest.product.dal.mysql.ProductFeeTierMapper;
import com.sam.invest.product.dal.mysql.ProductNavMapper;
import com.sam.invest.product.dal.mysql.ProductMapper;
import com.sam.invest.product.enums.ErrorCodeConstants;
import com.sam.invest.product.service.manager.ProductManager;
import com.sam.invest.system.enums.ApprovalActionType;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.system.service.approval.ApprovalPolicyChecker;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.system.service.scope.DataScopeServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import static com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem;

@Service
@RequiredArgsConstructor
public class ProductServiceImpl implements ProductService {

    /** 涨跌幅保留 2 位小数（百分比） */
    private static final int PCT_SCALE = 2;

    private final ProductMapper productMapper;
    private final ProductNavMapper productNavMapper;
    private final ProductFeeTierMapper feeTierMapper;
    private final TradeCalendarService tradeCalendarService;
    private final DataScopeService dataScopeService;
    private final ApprovalPolicyChecker approvalPolicyChecker;
    private final ProductManager productManager;

    @Override
    public PageResult<ProductRespVO> getProductPage(ProductPageReqVO pageReqVO) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        Page<ProductDO> page = productMapper.selectPage(new Page<>(pageReqVO.getPageNo(), pageReqVO.getPageSize()),
                new LambdaQueryWrapper<ProductDO>()
                        .eq(!scope.isAllOrg(), ProductDO::getOrgCode, scope.getOrgCode())
                        .in(scope.isProductTypeRestricted(), ProductDO::getType, scope.getAllowedProductTypes())
                        .and(StringUtils.hasText(pageReqVO.getKeyword()), w -> w
                                .like(ProductDO::getName, pageReqVO.getKeyword())
                                .or().like(ProductDO::getProductCode, pageReqVO.getKeyword())
                                .or().like(ProductDO::getShortName, pageReqVO.getKeyword()))
                        .eq(pageReqVO.getType() != null, ProductDO::getType, pageReqVO.getType())
                        .eq(pageReqVO.getStatus() != null, ProductDO::getStatus, pageReqVO.getStatus())
                        .orderByAsc(ProductDO::getProductCode));
        List<ProductRespVO> list = page.getRecords().stream().map(this::toRespVO).toList();
        fillNavChangePct(list);
        return PageResult.of(page.getTotal(), list);
    }

    @Override
    public ProductRespVO getProductDetail(Long id) {
        ProductDO product = getValidProduct(id);
        ProductRespVO vo = toRespVO(product);
        List<ProductNavDO> navs = productNavMapper.selectListByProductId(id);
        vo.setNavHistory(navs.stream().map(n -> {
            ProductRespVO.NavPoint p = new ProductRespVO.NavPoint();
            p.setNavDate(n.getNavDate().toString());
            p.setNav(n.getNav());
            p.setNavAcc(n.getNavAcc());
            p.setSourceCode(n.getSourceCode());
            p.setVersion(n.getVersion() == null ? 1 : n.getVersion());
            p.setCorrectedFlag(n.getCorrectedFlag() == null ? 0 : n.getCorrectedFlag());
            p.setCorrectionReason(n.getCorrectionReason());
            return p;
        }).toList());
        vo.setFeeTiers(listFeeTiers(id, null));
        fillNavChangePct(List.of(vo));
        return vo;
    }

    @Override
    public List<ProductDO> getProductListByIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return productMapper.selectList(new LambdaQueryWrapper<ProductDO>().in(ProductDO::getId, ids));
    }

    @Override
    public List<ProductDO> listActiveProducts() {
        return productMapper.selectList(new LambdaQueryWrapper<ProductDO>()
                .notIn(ProductDO::getStatus,
                        ProductDO.STATUS_LIQUIDATING, ProductDO.STATUS_RAISE_FAILED, ProductDO.STATUS_LIQUIDATED)
                .orderByAsc(ProductDO::getId));
    }

    @Override
    public List<ProductDO> listRaisingProducts() {
        return productMapper.selectList(new LambdaQueryWrapper<ProductDO>()
                .eq(ProductDO::getStatus, ProductDO.STATUS_RAISING)
                .orderByAsc(ProductDO::getId));
    }

    @Override
    public ProductDO getValidProduct(Long id) {
        ProductDO product = productMapper.selectById(id);
        if (product == null) {
            throw ErrorCodeConstants.PRODUCT_NOT_EXISTS.exception();
        }
        dataScopeService.checkProduct(product.getOrgCode(), product.getType());
        if (StringUtils.hasText(product.getBookCode())) {
            dataScopeService.checkBook(product.getBookCode());
        }
        return product;
    }

    @Override
    public Long createProduct(ProductSaveReqVO reqVO) {
        if (productMapper.selectByProductCode(reqVO.getProductCode()) != null) {
            throw ErrorCodeConstants.PRODUCT_CODE_DUPLICATE.exception();
        }
        dataScopeService.checkProductType(reqVO.getType());
        ProductDO product = new ProductDO();
        copyFromReq(reqVO, product);
        String org = dataScopeService.resolveOrgForWrite(reqVO.getOrgCode());
        product.setOrgCode(org);
        product.setBookCode(dataScopeService.resolveBookForWrite(reqVO.getBookCode(), org));
        // 新产品以面值 1.0 起步，等首条净值录入后更新
        product.setNav(BigDecimal.ONE);
        product.setNavAcc(BigDecimal.ONE);
        product.setStatus(reqVO.getStatus() != null ? reqVO.getStatus() : 0);
        if (!StringUtils.hasText(product.getRiskLevel())) {
            product.setRiskLevel("R2");
        }
        applyRuleDefaults(product);
        return productManager.createProductAtomically(product);
    }

    @Override
    public void updateProduct(ProductSaveReqVO reqVO) {
        ProductDO product = getValidProduct(reqVO.getId());
        dataScopeService.checkProductType(reqVO.getType());
        ProductDO sameCode = productMapper.selectByProductCode(reqVO.getProductCode());
        if (sameCode != null && !Objects.equals(sameCode.getId(), product.getId())) {
            throw ErrorCodeConstants.PRODUCT_CODE_DUPLICATE.exception();
        }
        boolean bankChanged = !Objects.equals(reqVO.getRaiseBankAccountNo(), product.getRaiseBankAccountNo())
                || !Objects.equals(reqVO.getRaiseBankNo(), product.getRaiseBankNo())
                || !Objects.equals(reqVO.getProductBankAccountNo(), product.getProductBankAccountNo())
                || !Objects.equals(reqVO.getProductBankNo(), product.getProductBankNo());
        if (bankChanged) {
            approvalPolicyChecker.checkDirectAllowed(ApprovalActionType.BANK_ACCOUNT_CHANGE, 0L,
                    "变更产品募集户/专户银行账户需经双人复核后生效");
        }
        String nextOrg = StringUtils.hasText(reqVO.getOrgCode())
                ? dataScopeService.resolveOrgForWrite(reqVO.getOrgCode())
                : DataScopeServiceImpl.normalizeOrg(product.getOrgCode());
        String remark = reqVO.getRemark() == null ? product.getRemark() : reqVO.getRemark();
        productManager.updateProductAtomically(product.getId(), reqVO, nextOrg, remark, getUsernameOrSystem());
    }

    @Override
    public void updateStatus(Long id, Integer status) {
        ProductDO p = getValidProduct(id);
        if (p.isLiquidatingOrFinal()) {
            throw new ServiceException(400, "清算中/募集失败/已清盘产品禁止普通状态切换");
        }
        if (Objects.equals(status, ProductDO.STATUS_LIQUIDATING)
                || Objects.equals(status, ProductDO.STATUS_RAISE_FAILED)
                || Objects.equals(status, ProductDO.STATUS_LIQUIDATED)) {
            throw new ServiceException(400, "清算/募集失败/清盘状态请通过对应业务流程推进");
        }
        productManager.updateStatusAtomically(id, status, getUsernameOrSystem());
    }

    @Override
    public BigDecimal getNavOnOrBefore(Long productId, LocalDate navDate) {
        if (navDate != null) {
            ProductNavDO point = productNavMapper.selectLatestOnOrBefore(productId, navDate);
            if (point != null && point.getNav() != null && point.getNav().compareTo(BigDecimal.ZERO) > 0) {
                return point.getNav();
            }
        }
        return getValidProduct(productId).getNav();
    }

    @Override
    public BigDecimal getNavForApplyDate(Long productId, LocalDate applyDate) {
        if (applyDate != null) {
            ProductNavDO exact = productNavMapper.selectByProductAndDate(productId, applyDate.toString());
            if (exact != null && exact.getNav() != null && exact.getNav().compareTo(BigDecimal.ZERO) > 0) {
                return exact.getNav();
            }
            ProductNavDO prior = productNavMapper.selectLatestOnOrBefore(productId, applyDate);
            if (prior != null && prior.getNav() != null && prior.getNav().compareTo(BigDecimal.ZERO) > 0) {
                return prior.getNav();
            }
        }
        return getValidProduct(productId).getNav();
    }

    @Override
    public ProductNavDO findOfficialNav(Long productId, LocalDate navDate) {
        if (navDate == null) {
            return null;
        }
        ProductNavDO point = productNavMapper.selectByProductAndDate(productId, navDate.toString());
        return point != null && isOfficialSource(point.getSourceCode()) && point.getNav() != null
                && point.getNav().signum() > 0 ? point : null;
    }

    private static boolean isOfficialSource(String sourceCode) {
        return "manual".equals(sourceCode) || "valuation-file".equals(sourceCode) || "ofd-05".equals(sourceCode);
    }

    @Override
    public void addNav(NavSaveReqVO reqVO) {
        addNav(reqVO, "manual");
    }

    @Override
    public void addNav(NavSaveReqVO reqVO, String sourceCode) {
        if (reqVO.getNavDate().isAfter(LocalDate.now())) {
            throw ErrorCodeConstants.PRODUCT_NAV_DATE_INVALID.exception();
        }
        if (!tradeCalendarService.isTradingDay(reqVO.getNavDate())) {
            throw ErrorCodeConstants.PRODUCT_NAV_NOT_TRADING_DAY.exception();
        }
        getValidProduct(reqVO.getProductId());
        ProductNavDO nav = new ProductNavDO();
        nav.setProductId(reqVO.getProductId());
        nav.setNavDate(reqVO.getNavDate());
        nav.setSourceCode(sourceCode);
        nav.setNav(reqVO.getNav());
        nav.setNavAcc(reqVO.getNavAcc() != null ? reqVO.getNavAcc() : reqVO.getNav());
        nav.setProfit10k(reqVO.getProfit10k());
        nav.setAnnualized7d(reqVO.getAnnualized7d());
        nav.setVersion(1);
        nav.setCorrectedFlag(0);
        productManager.addNavAtomically(reqVO, nav, isOfficialSource(sourceCode), getUsernameOrSystem());
    }

    /** 日涨跌幅 = (最新净值 / 上一净值日净值 - 1) × 100 */
    private void fillNavChangePct(List<ProductRespVO> list) {
        for (ProductRespVO vo : list) {
            if (vo.getNav() == null || vo.getNavDate() == null) {
                continue;
            }
            List<ProductNavDO> navs = productNavMapper.selectList(new LambdaQueryWrapper<ProductNavDO>()
                    .eq(ProductNavDO::getProductId, vo.getId())
                    .lt(ProductNavDO::getNavDate, vo.getNavDate())
                    .orderByDesc(ProductNavDO::getNavDate)
                    .last("LIMIT 1"));
            if (navs.isEmpty()) {
                vo.setNavChangePct(BigDecimal.ZERO);
                continue;
            }
            BigDecimal prev = navs.get(0).getNav();
            if (prev.compareTo(BigDecimal.ZERO) == 0) {
                vo.setNavChangePct(BigDecimal.ZERO);
                continue;
            }
            vo.setNavChangePct(vo.getNav().subtract(prev)
                    .divide(prev, 8, RoundingMode.HALF_UP)
                    .multiply(BigDecimal.valueOf(100))
                    .setScale(PCT_SCALE, RoundingMode.HALF_UP));
        }
    }

    private void copyFromReq(ProductSaveReqVO reqVO, ProductDO product) {
        product.setProductCode(reqVO.getProductCode());
        product.setName(reqVO.getName());
        product.setShortName(reqVO.getShortName());
        product.setType(reqVO.getType());
        product.setShareClass(StringUtils.hasText(reqVO.getShareClass()) ? reqVO.getShareClass().trim().toUpperCase() : "A");
        product.setRiskLevel(reqVO.getRiskLevel());
        product.setForbidMismatch(reqVO.getForbidMismatch());
        product.setCoolingPeriodHours(reqVO.getCoolingPeriodHours());
        product.setManager(reqVO.getManager());
        product.setCustodian(reqVO.getCustodian());
        product.setFeePurchase(reqVO.getFeePurchase());
        product.setFeeRedeem(reqVO.getFeeRedeem());
        product.setFeeManagement(reqVO.getFeeManagement());
        product.setFeeCustodian(reqVO.getFeeCustodian());
        product.setFeeSalesService(reqVO.getFeeSalesService() != null ? reqVO.getFeeSalesService() : BigDecimal.ZERO);
        product.setMinPurchaseAmount(reqVO.getMinPurchaseAmount());
        product.setMinAddPurchaseAmount(reqVO.getMinAddPurchaseAmount());
        product.setMaxSinglePurchaseAmount(reqVO.getMaxSinglePurchaseAmount());
        product.setDailyPurchaseLimit(reqVO.getDailyPurchaseLimit());
        product.setMaxHoldingAmount(reqVO.getMaxHoldingAmount());
        product.setMinRedeemShares(reqVO.getMinRedeemShares());
        product.setMinHoldingShares(reqVO.getMinHoldingShares());
        product.setEstDate(reqVO.getEstDate());
        product.setRaiseStartDate(reqVO.getRaiseStartDate());
        product.setRaiseEndDate(reqVO.getRaiseEndDate());
        product.setClosedEndDate(reqVO.getClosedEndDate());
        product.setRaiseInterestRate(reqVO.getRaiseInterestRate());
        product.setMinEstablishAmount(reqVO.getMinEstablishAmount());
        product.setMinEstablishHolders(reqVO.getMinEstablishHolders());
        product.setHugeRedeemEnabled(reqVO.getHugeRedeemEnabled());
        product.setHugeRedeemThreshold(reqVO.getHugeRedeemThreshold());
        product.setHugeRedeemPolicy(reqVO.getHugeRedeemPolicy());
        product.setQuickRedeemEnabled(reqVO.getQuickRedeemEnabled());
        product.setQuickRedeemDailyLimit(reqVO.getQuickRedeemDailyLimit());
        product.setQuickRedeemAdvanceMax(reqVO.getQuickRedeemAdvanceMax());
        product.setQuickRedeemAdvanceBalance(reqVO.getQuickRedeemAdvanceBalance());
        product.setProfit10k(reqVO.getProfit10k());
        product.setAnnualized7d(reqVO.getAnnualized7d());
        product.setRemark(reqVO.getRemark() == null ? product.getRemark() : reqVO.getRemark());
        product.setRaiseBankName(reqVO.getRaiseBankName());
        product.setRaiseBankAccountNo(reqVO.getRaiseBankAccountNo());
        product.setRaiseBankAccountName(reqVO.getRaiseBankAccountName());
        product.setRaiseBankNo(reqVO.getRaiseBankNo());
        product.setProductBankName(reqVO.getProductBankName());
        product.setProductBankAccountNo(reqVO.getProductBankAccountNo());
        product.setProductBankAccountName(reqVO.getProductBankAccountName());
        product.setProductBankNo(reqVO.getProductBankNo());
    }

    private ProductRespVO toRespVO(ProductDO product) {
        ProductRespVO vo = new ProductRespVO();
        vo.setId(product.getId());
        vo.setProductCode(product.getProductCode());
        vo.setName(product.getName());
        vo.setShortName(product.getShortName());
        vo.setType(product.getType());
        vo.setShareClass(StringUtils.hasText(product.getShareClass()) ? product.getShareClass() : "A");
        vo.setRiskLevel(product.getRiskLevel());
        vo.setForbidMismatch(product.getForbidMismatch() == null ? 1 : product.getForbidMismatch());
        vo.setCoolingPeriodHours(product.getCoolingPeriodHours() == null ? 0 : product.getCoolingPeriodHours());
        vo.setNav(product.getNav());
        vo.setNavAcc(product.getNavAcc());
        vo.setNavDate(product.getNavDate());
        vo.setScale(product.getScale());
        vo.setManager(product.getManager());
        vo.setCustodian(product.getCustodian());
        vo.setFeePurchase(product.getFeePurchase());
        vo.setFeeRedeem(product.getFeeRedeem());
        vo.setFeeManagement(product.getFeeManagement());
        vo.setFeeCustodian(product.getFeeCustodian() != null ? product.getFeeCustodian() : new BigDecimal("0.0020"));
        vo.setFeeSalesService(product.getFeeSalesService() != null ? product.getFeeSalesService() : BigDecimal.ZERO);
        vo.setMinPurchaseAmount(product.getMinPurchaseAmount() == null ? 10000L : product.getMinPurchaseAmount());
        vo.setMinAddPurchaseAmount(product.getMinAddPurchaseAmount() == null ? 10000L : product.getMinAddPurchaseAmount());
        vo.setMaxSinglePurchaseAmount(product.getMaxSinglePurchaseAmount());
        vo.setDailyPurchaseLimit(product.getDailyPurchaseLimit());
        vo.setMaxHoldingAmount(product.getMaxHoldingAmount());
        vo.setMinRedeemShares(product.getMinRedeemShares() == null ? BigDecimal.ONE : product.getMinRedeemShares());
        vo.setMinHoldingShares(product.getMinHoldingShares() == null ? BigDecimal.ZERO : product.getMinHoldingShares());
        vo.setEstDate(product.getEstDate());
        vo.setRaiseStartDate(product.getRaiseStartDate());
        vo.setRaiseEndDate(product.getRaiseEndDate());
        vo.setClosedEndDate(product.getClosedEndDate());
        vo.setRaiseInterestRate(product.getRaiseInterestRate());
        vo.setMinEstablishAmount(product.getMinEstablishAmount());
        vo.setMinEstablishHolders(product.getMinEstablishHolders());
        vo.setRaiseFailReason(product.getRaiseFailReason());
        vo.setLiquidateDate(product.getLiquidateDate());
        vo.setLiquidateReason(product.getLiquidateReason());
        vo.setHugeRedeemEnabled(product.getHugeRedeemEnabled() == null ? 0 : product.getHugeRedeemEnabled());
        vo.setHugeRedeemThreshold(product.effectiveHugeRedeemThreshold());
        vo.setHugeRedeemPolicy(product.effectiveHugeRedeemPolicy());
        vo.setQuickRedeemEnabled(product.getQuickRedeemEnabled() == null ? 0 : product.getQuickRedeemEnabled());
        vo.setQuickRedeemDailyLimit(product.getQuickRedeemDailyLimit());
        vo.setQuickRedeemAdvanceMax(product.getQuickRedeemAdvanceMax());
        vo.setQuickRedeemAdvanceBalance(product.getQuickRedeemAdvanceBalance());
        vo.setProfit10k(product.getProfit10k());
        vo.setAnnualized7d(product.getAnnualized7d());
        vo.setStatus(product.getStatus());
        vo.setOrgCode(DataScopeServiceImpl.normalizeOrg(product.getOrgCode()));
        vo.setBookCode(StringUtils.hasText(product.getBookCode()) ? product.getBookCode() : "BOOK-HQ");
        vo.setRemark(product.getRemark());
        vo.setCreateTime(product.getCreateTime());
        vo.setRaiseBankName(product.getRaiseBankName());
        vo.setRaiseBankAccountNo(product.getRaiseBankAccountNo());
        vo.setRaiseBankAccountName(product.getRaiseBankAccountName());
        vo.setRaiseBankNo(product.getRaiseBankNo());
        vo.setProductBankName(product.getProductBankName());
        vo.setProductBankAccountNo(product.getProductBankAccountNo());
        vo.setProductBankAccountName(product.getProductBankAccountName());
        vo.setProductBankNo(product.getProductBankNo());
        return vo;
    }

    @Override
    public List<ProductFeeTierVO> listFeeTiers(Long productId, Integer bizType) {
        return feeTierMapper.selectByProduct(productId, bizType).stream().map(t -> {
            ProductFeeTierVO vo = new ProductFeeTierVO();
            vo.setId(t.getId());
            vo.setBizType(t.getBizType());
            vo.setThresholdMin(t.getThresholdMin());
            vo.setThresholdMax(t.getThresholdMax());
            vo.setFeeRate(t.getFeeRate());
            vo.setIsPunitive(t.getIsPunitive());
            vo.setRemark(t.getRemark());
            return vo;
        }).toList();
    }

    @Override
    public void saveRules(ProductRulesSaveReqVO reqVO) {
        ProductDO product = getValidProduct(reqVO.getProductId());
        validateLimitConsistency(reqVO);
        List<ProductFeeTierDO> entities = List.of();
        boolean replaceFeeTiers = reqVO.getFeeTiers() != null;
        if (replaceFeeTiers) {
            validateFeeTiers(reqVO.getFeeTiers());
            entities = reqVO.getFeeTiers().stream().map(item -> {
                ProductFeeTierDO entity = new ProductFeeTierDO();
                entity.setProductId(product.getId());
                entity.setBizType(item.getBizType());
                entity.setThresholdMin(item.getThresholdMin());
                entity.setThresholdMax(item.getThresholdMax());
                entity.setFeeRate(item.getFeeRate());
                entity.setIsPunitive(item.getIsPunitive() != null && item.getIsPunitive() == 1 ? 1 : 0);
                entity.setRemark(item.getRemark());
                return entity;
            }).toList();
        }
        productManager.saveRulesAtomically(product.getId(), reqVO, entities, replaceFeeTiers, getUsernameOrSystem());
    }

    @Override
    public FeeRateMatch resolvePurchaseFeeRate(ProductDO product, Long amountFen) {
        List<ProductFeeTierDO> tiers = feeTierMapper.selectByProduct(product.getId(), 0);
        if (amountFen != null) {
            for (ProductFeeTierDO tier : tiers) {
                if (amountFen >= tier.getThresholdMin()
                        && (tier.getThresholdMax() == null || amountFen < tier.getThresholdMax())) {
                    String remark = StringUtils.hasText(tier.getRemark()) ? tier.getRemark() : "申购金额阶梯费率";
                    return new FeeRateMatch(tier.getFeeRate(), Integer.valueOf(1).equals(tier.getIsPunitive()), remark);
                }
            }
        }
        BigDecimal rate = product.getFeePurchase() == null ? BigDecimal.ZERO : product.getFeePurchase();
        return new FeeRateMatch(rate, false, "产品默认申购费率");
    }

    @Override
    public FeeRateMatch resolveRedeemFeeRate(ProductDO product, long holdingDays) {
        List<ProductFeeTierDO> tiers = feeTierMapper.selectByProduct(product.getId(), 1);
        long days = Math.max(0L, holdingDays);
        for (ProductFeeTierDO tier : tiers) {
            if (days >= tier.getThresholdMin()
                    && (tier.getThresholdMax() == null || days < tier.getThresholdMax())) {
                boolean punitive = Integer.valueOf(1).equals(tier.getIsPunitive());
                String remark = StringUtils.hasText(tier.getRemark())
                        ? tier.getRemark()
                        : (punitive ? "短期持有惩罚性赎回费率" : "持有期阶梯赎回费率");
                return new FeeRateMatch(tier.getFeeRate(), punitive, remark);
            }
        }
        BigDecimal rate = product.getFeeRedeem() == null ? BigDecimal.ZERO : product.getFeeRedeem();
        return new FeeRateMatch(rate, false, "产品默认赎回费率");
    }

    @Override
    public void consumeQuickRedeemPool(Long productId, Long amountFen) {
        if (amountFen == null || amountFen <= 0) {
            return;
        }
        ProductDO p = getValidProduct(productId);
        if (p.getQuickRedeemAdvanceMax() == null) {
            return;
        }
        productManager.consumeQuickRedeemPoolAtomically(productId, amountFen, getUsernameOrSystem());
    }

    @Override
    public void replenishQuickRedeemPool(Long productId, Long amountFen) {
        if (amountFen == null || amountFen <= 0) {
            return;
        }
        productManager.replenishQuickRedeemPoolAtomically(productId, amountFen, getUsernameOrSystem());
    }

    @Override
    public void markEstablished(Long productId, LocalDate establishDate) {
        ProductDO p = getValidProduct(productId);
        LocalDate est = establishDate != null ? establishDate : LocalDate.now();
        int nextStatus = (p.getClosedEndDate() != null && p.getClosedEndDate().isAfter(est)) ? 4 : 0;
        productManager.markEstablishedAtomically(productId, nextStatus, est, getUsernameOrSystem());
    }

    @Override
    public void markRaiseFailed(Long productId, String reason, String operator) {
        getValidProduct(productId);
        String safeReason = StringUtils.hasText(reason) ? reason.trim() : "未达最低成立门槛募集失败";
        if (safeReason.length() > 280) {
            safeReason = safeReason.substring(0, 280);
        }
        productManager.markRaiseFailedAtomically(productId, safeReason, operator);
    }

    @Override
    public void markLiquidating(Long productId, LocalDate liquidateDate, String reason, String operator) {
        ProductDO p = getValidProduct(productId);
        if (Integer.valueOf(ProductDO.STATUS_RAISING).equals(p.getStatus())) {
            throw new ServiceException(400, "募集中产品请走募集失败退款流程，不可直接发起清盘");
        }
        if (Integer.valueOf(ProductDO.STATUS_RAISE_FAILED).equals(p.getStatus())
                || Integer.valueOf(ProductDO.STATUS_LIQUIDATED).equals(p.getStatus())) {
            throw new ServiceException(400, "产品已处于终态（募集失败/已清盘），无需重复发起");
        }
        LocalDate target = liquidateDate != null ? liquidateDate : LocalDate.now();
        String safeReason = StringUtils.hasText(reason) ? reason.trim() : "发起产品清盘冻结";
        if (safeReason.length() > 280) {
            safeReason = safeReason.substring(0, 280);
        }
        productManager.markLiquidatingAtomically(productId, target, safeReason, operator);
    }

    @Override
    public void markLiquidated(Long productId, LocalDate liquidateDate, String operator) {
        getValidProduct(productId);
        LocalDate target = liquidateDate != null ? liquidateDate : LocalDate.now();
        productManager.markLiquidatedAtomically(productId, target, operator);
    }

    @Override
    public void updateMoneyFundYield(Long productId, LocalDate yieldDate,
                                     BigDecimal profit10k, BigDecimal annualized7d) {
        productManager.updateMoneyFundYieldAtomically(
                productId, yieldDate, profit10k, annualized7d, getUsernameOrSystem());
    }

    private void applyRuleDefaults(ProductDO product) {
        if (product.getForbidMismatch() == null) {
            product.setForbidMismatch(1);
        }
        if (product.getCoolingPeriodHours() == null) {
            product.setCoolingPeriodHours(0);
        }
        if (product.getFeeCustodian() == null) {
            product.setFeeCustodian(new BigDecimal("0.0020"));
        }
        if (product.getMinPurchaseAmount() == null) {
            product.setMinPurchaseAmount(10000L);
        }
        if (product.getMinAddPurchaseAmount() == null) {
            product.setMinAddPurchaseAmount(10000L);
        }
        if (product.getMinRedeemShares() == null) {
            product.setMinRedeemShares(BigDecimal.ONE);
        }
        if (product.getMinHoldingShares() == null) {
            product.setMinHoldingShares(BigDecimal.ZERO);
        }
        if (product.getRaiseInterestRate() == null) {
            product.setRaiseInterestRate(BigDecimal.ZERO);
        }
        if (product.getHugeRedeemEnabled() == null) {
            product.setHugeRedeemEnabled(0);
        }
        if (product.getHugeRedeemThreshold() == null) {
            product.setHugeRedeemThreshold(new BigDecimal("0.1000"));
        }
        if (!StringUtils.hasText(product.getHugeRedeemPolicy())) {
            product.setHugeRedeemPolicy(ProductDO.HUGE_POLICY_DEFER);
        }
        if (product.getQuickRedeemEnabled() == null) {
            product.setQuickRedeemEnabled(0);
        }
        if (product.getQuickRedeemAdvanceBalance() == null) {
            product.setQuickRedeemAdvanceBalance(
                    product.getQuickRedeemAdvanceMax() != null ? product.getQuickRedeemAdvanceMax() : 0L);
        }
    }

    private void validateLimitConsistency(ProductRulesSaveReqVO reqVO) {
        Long minFirst = reqVO.getMinPurchaseAmount();
        Long maxSingle = reqVO.getMaxSinglePurchaseAmount();
        Long dailyLimit = reqVO.getDailyPurchaseLimit();
        if (maxSingle != null && maxSingle <= 0) {
            throw new ServiceException(400, "单笔申购上限必须大于 0（留空表示不限）");
        }
        if (minFirst != null && maxSingle != null && maxSingle < minFirst) {
            throw new ServiceException(400, "单笔申购上限不能小于最低首次申购金额");
        }
        if (dailyLimit != null && maxSingle != null && dailyLimit < maxSingle) {
            throw new ServiceException(400, "单日累计申购上限不能小于单笔申购上限");
        }
        if (reqVO.getMaxHoldingAmount() != null && reqVO.getMaxHoldingAmount() <= 0) {
            throw new ServiceException(400, "单客户最大持有上限必须大于 0（留空表示不限）");
        }
    }

    private void validateFeeTiers(List<ProductFeeTierVO> tiers) {
        for (int bizType : List.of(0, 1)) {
            List<ProductFeeTierVO> sub = tiers.stream()
                    .filter(t -> Objects.equals(t.getBizType(), bizType))
                    .sorted(Comparator.comparingLong(ProductFeeTierVO::getThresholdMin))
                    .toList();
            Long prevMax = null;
            for (ProductFeeTierVO tier : sub) {
                if (tier.getThresholdMax() != null && tier.getThresholdMax() <= tier.getThresholdMin()) {
                    throw new ServiceException(400, "费率阶梯区间上限必须大于下限");
                }
                if (prevMax != null && tier.getThresholdMin() < prevMax) {
                    throw new ServiceException(400, (bizType == 0 ? "申购" : "赎回") + "阶梯费率区间存在重叠，请检查");
                }
                if (prevMax == null && !sub.isEmpty() && sub.indexOf(tier) > 0) {
                    throw new ServiceException(400, "上不封顶的区间只能作为最后一档");
                }
                prevMax = tier.getThresholdMax();
            }
        }
    }

    @Override
    public void updateProductBankAccounts(Long productId,
                                          String raiseBankName, String raiseBankAccountNo,
                                          String raiseBankAccountName, String raiseBankNo,
                                          String productBankName, String productBankAccountNo,
                                          String productBankAccountName, String productBankNo) {
        ProductDO product = getValidProduct(productId);
        approvalPolicyChecker.checkDirectAllowed(ApprovalActionType.BANK_ACCOUNT_CHANGE, 0L,
                "变更产品募集户/专户银行账户需经双人复核后生效");
        productManager.updateProductBankAccountsAtomically(product.getId(),
                raiseBankName, raiseBankAccountNo, raiseBankAccountName, raiseBankNo,
                productBankName, productBankAccountNo, productBankAccountName, productBankNo,
                getUsernameOrSystem());
    }

    @Override
    public ProductDO findByProductCode(String productCode) {
        if (!StringUtils.hasText(productCode)) {
            return null;
        }
        return productMapper.selectByProductCode(productCode.trim());
    }

    @Override
    public List<ProductNavDO> listNavsByDate(LocalDate navDate) {
        LocalDate target = navDate != null ? navDate : LocalDate.now();
        return productNavMapper.selectList(new LambdaQueryWrapper<ProductNavDO>()
                .eq(ProductNavDO::getNavDate, target.toString())
                .orderByAsc(ProductNavDO::getProductId));
    }

    @Override
    public ProductNavDO applyApprovedNavCorrection(Long productId, LocalDate navDate,
                                                 BigDecimal newNav, BigDecimal newNavAcc,
                                                 String reason, String operator) {
        approvalPolicyChecker.checkDirectAllowed(ApprovalActionType.NAV_CORRECTION, 0L,
                "正式净值更正必须先提交双人复核并由其他复核人审批通过后生效");
        ProductDO product = getValidProduct(productId);
        ProductNavDO existing = productNavMapper.selectByProductAndDate(productId, navDate.toString());
        if (existing == null || !isOfficialSource(existing.getSourceCode())) {
            throw new ServiceException(400, "该净值日尚未录入正式净值（manual/valuation-file），无需更正，请直接录入");
        }
        int nextVersion = (existing.getVersion() == null ? 1 : existing.getVersion()) + 1;
        BigDecimal resolvedNavAcc = newNavAcc != null ? newNavAcc : newNav;
        String op = StringUtils.hasText(operator) ? operator : getUsernameOrSystem();
        return productManager.applyApprovedNavCorrectionAtomically(
                product.getId(), existing.getId(), navDate, newNav, resolvedNavAcc, nextVersion, reason, op);
    }
}
