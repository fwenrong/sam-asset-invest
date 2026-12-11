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
import com.sam.invest.system.enums.ApprovalActionType;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.system.service.approval.ApprovalPolicyChecker;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.system.service.scope.DataScopeServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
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
                .ne(ProductDO::getStatus, 2)
                .orderByAsc(ProductDO::getId));
    }

    @Override
    public ProductDO getValidProduct(Long id) {
        ProductDO product = productMapper.selectById(id);
        if (product == null) {
            throw ErrorCodeConstants.PRODUCT_NOT_EXISTS.exception();
        }
        dataScopeService.checkProduct(product.getOrgCode(), product.getType());
        return product;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createProduct(ProductSaveReqVO reqVO) {
        if (productMapper.selectByProductCode(reqVO.getProductCode()) != null) {
            throw ErrorCodeConstants.PRODUCT_CODE_DUPLICATE.exception();
        }
        dataScopeService.checkProductType(reqVO.getType());
        ProductDO product = new ProductDO();
        copyFromReq(reqVO, product);
        product.setOrgCode(dataScopeService.resolveOrgForWrite(reqVO.getOrgCode()));
        // 新产品以面值 1.0 起步，等首条净值录入后更新
        product.setNav(BigDecimal.ONE);
        product.setNavAcc(BigDecimal.ONE);
        product.setStatus(reqVO.getStatus() != null ? reqVO.getStatus() : 0);
        if (!StringUtils.hasText(product.getRiskLevel())) {
            product.setRiskLevel("R2");
        }
        applyRuleDefaults(product);
        productMapper.insert(product);
        return product.getId();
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
        // 定向列更新，禁止整实体回写覆盖并发更新中的净值与状态
        productMapper.update(null, new LambdaUpdateWrapper<ProductDO>()
                .eq(ProductDO::getId, product.getId())
                .set(ProductDO::getOrgCode, nextOrg)
                .set(ProductDO::getProductCode, reqVO.getProductCode())
                .set(ProductDO::getName, reqVO.getName())
                .set(ProductDO::getShortName, reqVO.getShortName())
                .set(ProductDO::getType, reqVO.getType())
                .set(ProductDO::getRiskLevel, reqVO.getRiskLevel())
                .set(reqVO.getForbidMismatch() != null, ProductDO::getForbidMismatch, reqVO.getForbidMismatch())
                .set(reqVO.getCoolingPeriodHours() != null, ProductDO::getCoolingPeriodHours, reqVO.getCoolingPeriodHours())
                .set(ProductDO::getManager, reqVO.getManager())
                .set(ProductDO::getCustodian, reqVO.getCustodian())
                .set(ProductDO::getFeePurchase, reqVO.getFeePurchase())
                .set(ProductDO::getFeeRedeem, reqVO.getFeeRedeem())
                .set(ProductDO::getFeeManagement, reqVO.getFeeManagement())
                .set(reqVO.getFeeCustodian() != null, ProductDO::getFeeCustodian, reqVO.getFeeCustodian())
                .set(reqVO.getMinPurchaseAmount() != null, ProductDO::getMinPurchaseAmount, reqVO.getMinPurchaseAmount())
                .set(reqVO.getMinAddPurchaseAmount() != null, ProductDO::getMinAddPurchaseAmount, reqVO.getMinAddPurchaseAmount())
                .set(reqVO.getMaxSinglePurchaseAmount() != null, ProductDO::getMaxSinglePurchaseAmount, reqVO.getMaxSinglePurchaseAmount())
                .set(reqVO.getDailyPurchaseLimit() != null, ProductDO::getDailyPurchaseLimit, reqVO.getDailyPurchaseLimit())
                .set(reqVO.getMaxHoldingAmount() != null, ProductDO::getMaxHoldingAmount, reqVO.getMaxHoldingAmount())
                .set(reqVO.getMinRedeemShares() != null, ProductDO::getMinRedeemShares, reqVO.getMinRedeemShares())
                .set(reqVO.getMinHoldingShares() != null, ProductDO::getMinHoldingShares, reqVO.getMinHoldingShares())
                .set(ProductDO::getEstDate, reqVO.getEstDate())
                .set(reqVO.getRaiseStartDate() != null, ProductDO::getRaiseStartDate, reqVO.getRaiseStartDate())
                .set(reqVO.getRaiseEndDate() != null, ProductDO::getRaiseEndDate, reqVO.getRaiseEndDate())
                .set(reqVO.getClosedEndDate() != null, ProductDO::getClosedEndDate, reqVO.getClosedEndDate())
                .set(reqVO.getRaiseInterestRate() != null, ProductDO::getRaiseInterestRate, reqVO.getRaiseInterestRate())
                .set(reqVO.getHugeRedeemEnabled() != null, ProductDO::getHugeRedeemEnabled, reqVO.getHugeRedeemEnabled())
                .set(reqVO.getHugeRedeemThreshold() != null, ProductDO::getHugeRedeemThreshold, reqVO.getHugeRedeemThreshold())
                .set(StringUtils.hasText(reqVO.getHugeRedeemPolicy()), ProductDO::getHugeRedeemPolicy, reqVO.getHugeRedeemPolicy())
                .set(reqVO.getQuickRedeemEnabled() != null, ProductDO::getQuickRedeemEnabled, reqVO.getQuickRedeemEnabled())
                .set(reqVO.getQuickRedeemDailyLimit() != null, ProductDO::getQuickRedeemDailyLimit, reqVO.getQuickRedeemDailyLimit())
                .set(reqVO.getQuickRedeemAdvanceMax() != null, ProductDO::getQuickRedeemAdvanceMax, reqVO.getQuickRedeemAdvanceMax())
                .set(reqVO.getQuickRedeemAdvanceBalance() != null, ProductDO::getQuickRedeemAdvanceBalance, reqVO.getQuickRedeemAdvanceBalance())
                .set(ProductDO::getRemark, reqVO.getRemark() == null ? product.getRemark() : reqVO.getRemark())
                .set(ProductDO::getRaiseBankName, reqVO.getRaiseBankName())
                .set(ProductDO::getRaiseBankAccountNo, reqVO.getRaiseBankAccountNo())
                .set(ProductDO::getRaiseBankAccountName, reqVO.getRaiseBankAccountName())
                .set(ProductDO::getRaiseBankNo, reqVO.getRaiseBankNo())
                .set(ProductDO::getProductBankName, reqVO.getProductBankName())
                .set(ProductDO::getProductBankAccountNo, reqVO.getProductBankAccountNo())
                .set(ProductDO::getProductBankAccountName, reqVO.getProductBankAccountName())
                .set(ProductDO::getProductBankNo, reqVO.getProductBankNo())
                .set(ProductDO::getUpdater, getUsernameOrSystem()));
    }

    @Override
    public void updateStatus(Long id, Integer status) {
        getValidProduct(id);
        productMapper.update(null, new LambdaUpdateWrapper<ProductDO>()
                .eq(ProductDO::getId, id)
                .set(ProductDO::getStatus, status)
                .set(ProductDO::getUpdater, getUsernameOrSystem()));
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
        return "manual".equals(sourceCode) || "valuation-file".equals(sourceCode);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addNav(NavSaveReqVO reqVO) {
        addNav(reqVO, "manual");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addNav(NavSaveReqVO reqVO, String sourceCode) {
        if (reqVO.getNavDate().isAfter(LocalDate.now())) {
            throw ErrorCodeConstants.PRODUCT_NAV_DATE_INVALID.exception();
        }
        if (!tradeCalendarService.isTradingDay(reqVO.getNavDate())) {
            throw ErrorCodeConstants.PRODUCT_NAV_NOT_TRADING_DAY.exception();
        }
        getValidProduct(reqVO.getProductId());
        ProductNavDO existing = productNavMapper.selectByProductAndDate(reqVO.getProductId(), reqVO.getNavDate().toString());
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
        if (existing == null) {
            productNavMapper.insert(nav);
        } else {
            if (!isOfficialSource(sourceCode) || isOfficialSource(existing.getSourceCode())) {
                throw ErrorCodeConstants.PRODUCT_NAV_DATE_EXISTS.exception();
            }
            int updated = productNavMapper.update(null, new LambdaUpdateWrapper<ProductNavDO>()
                    .eq(ProductNavDO::getId, existing.getId())
                    .and(w -> w.isNull(ProductNavDO::getSourceCode)
                            .or().notIn(ProductNavDO::getSourceCode, "manual", "valuation-file"))
                    .set(ProductNavDO::getSourceCode, sourceCode)
                    .set(ProductNavDO::getNav, nav.getNav())
                    .set(ProductNavDO::getNavAcc, nav.getNavAcc())
                    .set(ProductNavDO::getProfit10k, nav.getProfit10k())
                    .set(ProductNavDO::getAnnualized7d, nav.getAnnualized7d())
                    .set(ProductNavDO::getUpdater, getUsernameOrSystem()));
            if (updated == 0) {
                throw ErrorCodeConstants.PRODUCT_NAV_DATE_EXISTS.exception();
            }
        }

        // 定向列更新：禁止整实体回写（并发下会把读取时的旧 status 覆盖回去）
        productMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ProductDO>()
                .eq(ProductDO::getId, reqVO.getProductId())
                .and(w -> w.isNull(ProductDO::getNavDate).or().le(ProductDO::getNavDate, reqVO.getNavDate()))
                .set(ProductDO::getNav, reqVO.getNav())
                .set(ProductDO::getNavAcc, nav.getNavAcc())
                .set(ProductDO::getNavDate, reqVO.getNavDate())
                .set(reqVO.getProfit10k() != null, ProductDO::getProfit10k, reqVO.getProfit10k())
                .set(reqVO.getAnnualized7d() != null, ProductDO::getAnnualized7d, reqVO.getAnnualized7d())
                .set(ProductDO::getUpdater, getUsernameOrSystem()));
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
        product.setRiskLevel(reqVO.getRiskLevel());
        product.setForbidMismatch(reqVO.getForbidMismatch());
        product.setCoolingPeriodHours(reqVO.getCoolingPeriodHours());
        product.setManager(reqVO.getManager());
        product.setCustodian(reqVO.getCustodian());
        product.setFeePurchase(reqVO.getFeePurchase());
        product.setFeeRedeem(reqVO.getFeeRedeem());
        product.setFeeManagement(reqVO.getFeeManagement());
        product.setFeeCustodian(reqVO.getFeeCustodian());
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
    @Transactional(rollbackFor = Exception.class)
    public void saveRules(ProductRulesSaveReqVO reqVO) {
        ProductDO product = getValidProduct(reqVO.getProductId());
        validateLimitConsistency(reqVO);
        String operator = getUsernameOrSystem();
        productMapper.update(null, new LambdaUpdateWrapper<ProductDO>()
                .eq(ProductDO::getId, product.getId())
                .set(ProductDO::getForbidMismatch, reqVO.getForbidMismatch() == null ? 1 : reqVO.getForbidMismatch())
                .set(reqVO.getCoolingPeriodHours() != null, ProductDO::getCoolingPeriodHours, reqVO.getCoolingPeriodHours())
                .set(ProductDO::getMinPurchaseAmount, reqVO.getMinPurchaseAmount() == null ? 10000L : reqVO.getMinPurchaseAmount())
                .set(ProductDO::getMinAddPurchaseAmount, reqVO.getMinAddPurchaseAmount() == null ? 10000L : reqVO.getMinAddPurchaseAmount())
                .set(ProductDO::getMaxSinglePurchaseAmount, reqVO.getMaxSinglePurchaseAmount())
                .set(ProductDO::getDailyPurchaseLimit, reqVO.getDailyPurchaseLimit())
                .set(ProductDO::getMaxHoldingAmount, reqVO.getMaxHoldingAmount())
                .set(ProductDO::getMinRedeemShares, reqVO.getMinRedeemShares() == null ? BigDecimal.ONE : reqVO.getMinRedeemShares())
                .set(ProductDO::getMinHoldingShares, reqVO.getMinHoldingShares() == null ? BigDecimal.ZERO : reqVO.getMinHoldingShares())
                .set(reqVO.getRaiseStartDate() != null, ProductDO::getRaiseStartDate, reqVO.getRaiseStartDate())
                .set(reqVO.getRaiseEndDate() != null, ProductDO::getRaiseEndDate, reqVO.getRaiseEndDate())
                .set(reqVO.getClosedEndDate() != null, ProductDO::getClosedEndDate, reqVO.getClosedEndDate())
                .set(reqVO.getRaiseInterestRate() != null, ProductDO::getRaiseInterestRate, reqVO.getRaiseInterestRate())
                .set(reqVO.getHugeRedeemEnabled() != null, ProductDO::getHugeRedeemEnabled, reqVO.getHugeRedeemEnabled())
                .set(reqVO.getHugeRedeemThreshold() != null, ProductDO::getHugeRedeemThreshold, reqVO.getHugeRedeemThreshold())
                .set(StringUtils.hasText(reqVO.getHugeRedeemPolicy()), ProductDO::getHugeRedeemPolicy, reqVO.getHugeRedeemPolicy())
                .set(reqVO.getQuickRedeemEnabled() != null, ProductDO::getQuickRedeemEnabled, reqVO.getQuickRedeemEnabled())
                .set(reqVO.getQuickRedeemDailyLimit() != null, ProductDO::getQuickRedeemDailyLimit, reqVO.getQuickRedeemDailyLimit())
                .set(reqVO.getQuickRedeemAdvanceMax() != null, ProductDO::getQuickRedeemAdvanceMax, reqVO.getQuickRedeemAdvanceMax())
                .set(reqVO.getQuickRedeemAdvanceBalance() != null, ProductDO::getQuickRedeemAdvanceBalance, reqVO.getQuickRedeemAdvanceBalance())
                .set(ProductDO::getUpdater, operator));

        if (reqVO.getFeeTiers() != null) {
            validateFeeTiers(reqVO.getFeeTiers());
            feeTierMapper.delete(new LambdaQueryWrapper<ProductFeeTierDO>()
                    .eq(ProductFeeTierDO::getProductId, product.getId()));
            for (ProductFeeTierVO item : reqVO.getFeeTiers()) {
                ProductFeeTierDO entity = new ProductFeeTierDO();
                entity.setProductId(product.getId());
                entity.setBizType(item.getBizType());
                entity.setThresholdMin(item.getThresholdMin());
                entity.setThresholdMax(item.getThresholdMax());
                entity.setFeeRate(item.getFeeRate());
                entity.setIsPunitive(item.getIsPunitive() != null && item.getIsPunitive() == 1 ? 1 : 0);
                entity.setRemark(item.getRemark());
                feeTierMapper.insert(entity);
            }
        }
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
    @Transactional(rollbackFor = Exception.class)
    public void consumeQuickRedeemPool(Long productId, Long amountFen) {
        if (amountFen == null || amountFen <= 0) {
            return;
        }
        ProductDO p = getValidProduct(productId);
        if (p.getQuickRedeemAdvanceMax() == null) {
            return;
        }
        int rows = productMapper.deductQuickRedeemPool(productId, amountFen, getUsernameOrSystem());
        if (rows == 0) {
            throw ErrorCodeConstants.QUICK_REDEEM_POOL_INSUFFICIENT.exception();
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void replenishQuickRedeemPool(Long productId, Long amountFen) {
        if (amountFen == null || amountFen <= 0) {
            return;
        }
        productMapper.replenishQuickRedeemPool(productId, amountFen, getUsernameOrSystem());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void markEstablished(Long productId, LocalDate establishDate) {
        ProductDO p = getValidProduct(productId);
        LocalDate est = establishDate != null ? establishDate : LocalDate.now();
        int nextStatus = (p.getClosedEndDate() != null && p.getClosedEndDate().isAfter(est)) ? 4 : 0;
        productMapper.update(null, new LambdaUpdateWrapper<ProductDO>()
                .eq(ProductDO::getId, productId)
                .set(ProductDO::getStatus, nextStatus)
                .set(ProductDO::getEstDate, est)
                .set(ProductDO::getUpdater, getUsernameOrSystem()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateMoneyFundYield(Long productId, LocalDate yieldDate,
                                     BigDecimal profit10k, BigDecimal annualized7d) {
        productMapper.update(null, new LambdaUpdateWrapper<ProductDO>()
                .eq(ProductDO::getId, productId)
                .set(ProductDO::getProfit10k, profit10k)
                .set(ProductDO::getAnnualized7d, annualized7d)
                .set(ProductDO::getNavDate, yieldDate)
                .set(ProductDO::getUpdater, getUsernameOrSystem()));
        ProductNavDO existing = productNavMapper.selectByProductAndDate(productId, yieldDate.toString());
        if (existing == null) {
            ProductNavDO nav = new ProductNavDO();
            nav.setProductId(productId);
            nav.setNavDate(yieldDate);
            nav.setNav(BigDecimal.ONE);
            nav.setNavAcc(BigDecimal.ONE);
            nav.setProfit10k(profit10k);
            nav.setAnnualized7d(annualized7d);
            productNavMapper.insert(nav);
        } else {
            productNavMapper.update(null, new LambdaUpdateWrapper<ProductNavDO>()
                    .eq(ProductNavDO::getId, existing.getId())
                    .set(ProductNavDO::getProfit10k, profit10k)
                    .set(ProductNavDO::getAnnualized7d, annualized7d)
                    .set(ProductNavDO::getUpdater, getUsernameOrSystem()));
        }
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
    @Transactional(rollbackFor = Exception.class)
    public void updateProductBankAccounts(Long productId,
                                          String raiseBankName, String raiseBankAccountNo,
                                          String raiseBankAccountName, String raiseBankNo,
                                          String productBankName, String productBankAccountNo,
                                          String productBankAccountName, String productBankNo) {
        ProductDO product = getValidProduct(productId);
        approvalPolicyChecker.checkDirectAllowed(ApprovalActionType.BANK_ACCOUNT_CHANGE, 0L,
                "变更产品募集户/专户银行账户需经双人复核后生效");
        productMapper.update(null, new LambdaUpdateWrapper<ProductDO>()
                .eq(ProductDO::getId, product.getId())
                .set(StringUtils.hasText(raiseBankName), ProductDO::getRaiseBankName, raiseBankName)
                .set(StringUtils.hasText(raiseBankAccountNo), ProductDO::getRaiseBankAccountNo, raiseBankAccountNo)
                .set(StringUtils.hasText(raiseBankAccountName), ProductDO::getRaiseBankAccountName, raiseBankAccountName)
                .set(StringUtils.hasText(raiseBankNo), ProductDO::getRaiseBankNo, raiseBankNo)
                .set(StringUtils.hasText(productBankName), ProductDO::getProductBankName, productBankName)
                .set(StringUtils.hasText(productBankAccountNo), ProductDO::getProductBankAccountNo, productBankAccountNo)
                .set(StringUtils.hasText(productBankAccountName), ProductDO::getProductBankAccountName, productBankAccountName)
                .set(StringUtils.hasText(productBankNo), ProductDO::getProductBankNo, productBankNo)
                .set(ProductDO::getUpdater, getUsernameOrSystem()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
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
        int updated = productNavMapper.update(null, new LambdaUpdateWrapper<ProductNavDO>()
                .eq(ProductNavDO::getId, existing.getId())
                .set(ProductNavDO::getNav, newNav)
                .set(ProductNavDO::getNavAcc, resolvedNavAcc)
                .set(ProductNavDO::getVersion, nextVersion)
                .set(ProductNavDO::getCorrectedFlag, 1)
                .set(ProductNavDO::getCorrectionReason, reason)
                .set(ProductNavDO::getUpdater, op));
        if (updated == 0) {
            throw new ServiceException(409, "正式净值更正更新失败，请重试");
        }
        productMapper.update(null, new LambdaUpdateWrapper<ProductDO>()
                .eq(ProductDO::getId, product.getId())
                .and(w -> w.isNull(ProductDO::getNavDate).or().le(ProductDO::getNavDate, navDate))
                .set(ProductDO::getNav, newNav)
                .set(ProductDO::getNavAcc, resolvedNavAcc)
                .set(ProductDO::getNavDate, navDate)
                .set(ProductDO::getUpdater, op));
        return productNavMapper.selectById(existing.getId());
    }
}
