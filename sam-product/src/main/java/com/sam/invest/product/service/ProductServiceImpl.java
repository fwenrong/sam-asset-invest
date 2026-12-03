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
import com.sam.invest.system.service.TradeCalendarService;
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

    @Override
    public PageResult<ProductRespVO> getProductPage(ProductPageReqVO pageReqVO) {
        Page<ProductDO> page = productMapper.selectPage(new Page<>(pageReqVO.getPageNo(), pageReqVO.getPageSize()),
                new LambdaQueryWrapper<ProductDO>()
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
    public ProductDO getValidProduct(Long id) {
        ProductDO product = productMapper.selectById(id);
        if (product == null) {
            throw ErrorCodeConstants.PRODUCT_NOT_EXISTS.exception();
        }
        return product;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createProduct(ProductSaveReqVO reqVO) {
        if (productMapper.selectByProductCode(reqVO.getProductCode()) != null) {
            throw ErrorCodeConstants.PRODUCT_CODE_DUPLICATE.exception();
        }
        ProductDO product = new ProductDO();
        copyFromReq(reqVO, product);
        // 新产品以面值 1.0 起步，等首条净值录入后更新
        product.setNav(BigDecimal.ONE);
        product.setNavAcc(BigDecimal.ONE);
        product.setStatus(0);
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
        ProductDO sameCode = productMapper.selectByProductCode(reqVO.getProductCode());
        if (sameCode != null && !Objects.equals(sameCode.getId(), product.getId())) {
            throw ErrorCodeConstants.PRODUCT_CODE_DUPLICATE.exception();
        }
        // 定向列更新，禁止整实体回写覆盖并发更新中的净值与状态
        productMapper.update(null, new LambdaUpdateWrapper<ProductDO>()
                .eq(ProductDO::getId, product.getId())
                .set(ProductDO::getProductCode, reqVO.getProductCode())
                .set(ProductDO::getName, reqVO.getName())
                .set(ProductDO::getShortName, reqVO.getShortName())
                .set(ProductDO::getType, reqVO.getType())
                .set(ProductDO::getRiskLevel, reqVO.getRiskLevel())
                .set(reqVO.getForbidMismatch() != null, ProductDO::getForbidMismatch, reqVO.getForbidMismatch())
                .set(ProductDO::getManager, reqVO.getManager())
                .set(ProductDO::getCustodian, reqVO.getCustodian())
                .set(ProductDO::getFeePurchase, reqVO.getFeePurchase())
                .set(ProductDO::getFeeRedeem, reqVO.getFeeRedeem())
                .set(ProductDO::getFeeManagement, reqVO.getFeeManagement())
                .set(reqVO.getMinPurchaseAmount() != null, ProductDO::getMinPurchaseAmount, reqVO.getMinPurchaseAmount())
                .set(reqVO.getMinAddPurchaseAmount() != null, ProductDO::getMinAddPurchaseAmount, reqVO.getMinAddPurchaseAmount())
                .set(reqVO.getMaxSinglePurchaseAmount() != null, ProductDO::getMaxSinglePurchaseAmount, reqVO.getMaxSinglePurchaseAmount())
                .set(reqVO.getDailyPurchaseLimit() != null, ProductDO::getDailyPurchaseLimit, reqVO.getDailyPurchaseLimit())
                .set(reqVO.getMaxHoldingAmount() != null, ProductDO::getMaxHoldingAmount, reqVO.getMaxHoldingAmount())
                .set(reqVO.getMinRedeemShares() != null, ProductDO::getMinRedeemShares, reqVO.getMinRedeemShares())
                .set(reqVO.getMinHoldingShares() != null, ProductDO::getMinHoldingShares, reqVO.getMinHoldingShares())
                .set(ProductDO::getEstDate, reqVO.getEstDate())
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
    @Transactional(rollbackFor = Exception.class)
    public void addNav(NavSaveReqVO reqVO) {
        if (reqVO.getNavDate().isAfter(LocalDate.now())) {
            throw ErrorCodeConstants.PRODUCT_NAV_DATE_INVALID.exception();
        }
        if (!tradeCalendarService.isTradingDay(reqVO.getNavDate())) {
            throw ErrorCodeConstants.PRODUCT_NAV_NOT_TRADING_DAY.exception();
        }
        getValidProduct(reqVO.getProductId());
        if (productNavMapper.selectByProductAndDate(reqVO.getProductId(), reqVO.getNavDate().toString()) != null) {
            throw ErrorCodeConstants.PRODUCT_NAV_DATE_EXISTS.exception();
        }
        ProductNavDO nav = new ProductNavDO();
        nav.setProductId(reqVO.getProductId());
        nav.setNavDate(reqVO.getNavDate());
        nav.setNav(reqVO.getNav());
        nav.setNavAcc(reqVO.getNavAcc() != null ? reqVO.getNavAcc() : reqVO.getNav());
        productNavMapper.insert(nav);

        // 定向列更新：禁止整实体回写（并发下会把读取时的旧 status 覆盖回去）
        productMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ProductDO>()
                .eq(ProductDO::getId, reqVO.getProductId())
                .set(ProductDO::getNav, reqVO.getNav())
                .set(ProductDO::getNavAcc, nav.getNavAcc())
                .set(ProductDO::getNavDate, reqVO.getNavDate())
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
        product.setManager(reqVO.getManager());
        product.setCustodian(reqVO.getCustodian());
        product.setFeePurchase(reqVO.getFeePurchase());
        product.setFeeRedeem(reqVO.getFeeRedeem());
        product.setFeeManagement(reqVO.getFeeManagement());
        product.setMinPurchaseAmount(reqVO.getMinPurchaseAmount());
        product.setMinAddPurchaseAmount(reqVO.getMinAddPurchaseAmount());
        product.setMaxSinglePurchaseAmount(reqVO.getMaxSinglePurchaseAmount());
        product.setDailyPurchaseLimit(reqVO.getDailyPurchaseLimit());
        product.setMaxHoldingAmount(reqVO.getMaxHoldingAmount());
        product.setMinRedeemShares(reqVO.getMinRedeemShares());
        product.setMinHoldingShares(reqVO.getMinHoldingShares());
        product.setEstDate(reqVO.getEstDate());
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
        vo.setNav(product.getNav());
        vo.setNavAcc(product.getNavAcc());
        vo.setNavDate(product.getNavDate());
        vo.setScale(product.getScale());
        vo.setManager(product.getManager());
        vo.setCustodian(product.getCustodian());
        vo.setFeePurchase(product.getFeePurchase());
        vo.setFeeRedeem(product.getFeeRedeem());
        vo.setFeeManagement(product.getFeeManagement());
        vo.setMinPurchaseAmount(product.getMinPurchaseAmount() == null ? 10000L : product.getMinPurchaseAmount());
        vo.setMinAddPurchaseAmount(product.getMinAddPurchaseAmount() == null ? 10000L : product.getMinAddPurchaseAmount());
        vo.setMaxSinglePurchaseAmount(product.getMaxSinglePurchaseAmount());
        vo.setDailyPurchaseLimit(product.getDailyPurchaseLimit());
        vo.setMaxHoldingAmount(product.getMaxHoldingAmount());
        vo.setMinRedeemShares(product.getMinRedeemShares() == null ? BigDecimal.ONE : product.getMinRedeemShares());
        vo.setMinHoldingShares(product.getMinHoldingShares() == null ? BigDecimal.ZERO : product.getMinHoldingShares());
        vo.setEstDate(product.getEstDate());
        vo.setStatus(product.getStatus());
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
                .set(ProductDO::getMinPurchaseAmount, reqVO.getMinPurchaseAmount() == null ? 10000L : reqVO.getMinPurchaseAmount())
                .set(ProductDO::getMinAddPurchaseAmount, reqVO.getMinAddPurchaseAmount() == null ? 10000L : reqVO.getMinAddPurchaseAmount())
                .set(ProductDO::getMaxSinglePurchaseAmount, reqVO.getMaxSinglePurchaseAmount())
                .set(ProductDO::getDailyPurchaseLimit, reqVO.getDailyPurchaseLimit())
                .set(ProductDO::getMaxHoldingAmount, reqVO.getMaxHoldingAmount())
                .set(ProductDO::getMinRedeemShares, reqVO.getMinRedeemShares() == null ? BigDecimal.ONE : reqVO.getMinRedeemShares())
                .set(ProductDO::getMinHoldingShares, reqVO.getMinHoldingShares() == null ? BigDecimal.ZERO : reqVO.getMinHoldingShares())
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

    private void applyRuleDefaults(ProductDO product) {
        if (product.getForbidMismatch() == null) {
            product.setForbidMismatch(1);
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
}
