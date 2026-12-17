package com.sam.invest.product.service.manager;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.product.controller.vo.NavSaveReqVO;
import com.sam.invest.product.controller.vo.ProductRulesSaveReqVO;
import com.sam.invest.product.controller.vo.ProductSaveReqVO;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.dal.dataobject.ProductFeeTierDO;
import com.sam.invest.product.dal.dataobject.ProductNavDO;
import com.sam.invest.product.dal.mysql.ProductFeeTierMapper;
import com.sam.invest.product.dal.mysql.ProductMapper;
import com.sam.invest.product.dal.mysql.ProductNavMapper;
import com.sam.invest.product.enums.ErrorCodeConstants;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 产品、净值与费率阶梯原子事务 Manager：仅承载最小化数据库写入，交易日历/权限/行情拉取均在事务外。
 */
@Component
@RequiredArgsConstructor
public class ProductManager {

    private final ProductMapper productMapper;
    private final ProductNavMapper productNavMapper;
    private final ProductFeeTierMapper feeTierMapper;

    @Transactional(rollbackFor = Exception.class)
    public Long createProductAtomically(ProductDO product) {
        productMapper.insert(product);
        return product.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateProductAtomically(Long productId, ProductSaveReqVO reqVO,
                                        String nextOrg, String remark, String operator) {
        productMapper.update(null, new LambdaUpdateWrapper<ProductDO>()
                .eq(ProductDO::getId, productId)
                .set(ProductDO::getOrgCode, nextOrg)
                .set(ProductDO::getProductCode, reqVO.getProductCode())
                .set(ProductDO::getName, reqVO.getName())
                .set(ProductDO::getShortName, reqVO.getShortName())
                .set(ProductDO::getType, reqVO.getType())
                .set(StringUtils.hasText(reqVO.getShareClass()), ProductDO::getShareClass, reqVO.getShareClass())
                .set(ProductDO::getRiskLevel, reqVO.getRiskLevel())
                .set(reqVO.getForbidMismatch() != null, ProductDO::getForbidMismatch, reqVO.getForbidMismatch())
                .set(reqVO.getCoolingPeriodHours() != null, ProductDO::getCoolingPeriodHours, reqVO.getCoolingPeriodHours())
                .set(ProductDO::getManager, reqVO.getManager())
                .set(ProductDO::getCustodian, reqVO.getCustodian())
                .set(ProductDO::getFeePurchase, reqVO.getFeePurchase())
                .set(ProductDO::getFeeRedeem, reqVO.getFeeRedeem())
                .set(ProductDO::getFeeManagement, reqVO.getFeeManagement())
                .set(reqVO.getFeeCustodian() != null, ProductDO::getFeeCustodian, reqVO.getFeeCustodian())
                .set(reqVO.getFeeSalesService() != null, ProductDO::getFeeSalesService, reqVO.getFeeSalesService())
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
                .set(reqVO.getMinEstablishAmount() != null, ProductDO::getMinEstablishAmount, reqVO.getMinEstablishAmount())
                .set(reqVO.getMinEstablishHolders() != null, ProductDO::getMinEstablishHolders, reqVO.getMinEstablishHolders())
                .set(reqVO.getHugeRedeemEnabled() != null, ProductDO::getHugeRedeemEnabled, reqVO.getHugeRedeemEnabled())
                .set(reqVO.getHugeRedeemThreshold() != null, ProductDO::getHugeRedeemThreshold, reqVO.getHugeRedeemThreshold())
                .set(StringUtils.hasText(reqVO.getHugeRedeemPolicy()), ProductDO::getHugeRedeemPolicy, reqVO.getHugeRedeemPolicy())
                .set(reqVO.getQuickRedeemEnabled() != null, ProductDO::getQuickRedeemEnabled, reqVO.getQuickRedeemEnabled())
                .set(reqVO.getQuickRedeemDailyLimit() != null, ProductDO::getQuickRedeemDailyLimit, reqVO.getQuickRedeemDailyLimit())
                .set(reqVO.getQuickRedeemAdvanceMax() != null, ProductDO::getQuickRedeemAdvanceMax, reqVO.getQuickRedeemAdvanceMax())
                .set(reqVO.getQuickRedeemAdvanceBalance() != null, ProductDO::getQuickRedeemAdvanceBalance, reqVO.getQuickRedeemAdvanceBalance())
                .set(ProductDO::getRemark, remark)
                .set(ProductDO::getRaiseBankName, reqVO.getRaiseBankName())
                .set(ProductDO::getRaiseBankAccountNo, reqVO.getRaiseBankAccountNo())
                .set(ProductDO::getRaiseBankAccountName, reqVO.getRaiseBankAccountName())
                .set(ProductDO::getRaiseBankNo, reqVO.getRaiseBankNo())
                .set(ProductDO::getProductBankName, reqVO.getProductBankName())
                .set(ProductDO::getProductBankAccountNo, reqVO.getProductBankAccountNo())
                .set(ProductDO::getProductBankAccountName, reqVO.getProductBankAccountName())
                .set(ProductDO::getProductBankNo, reqVO.getProductBankNo())
                .set(ProductDO::getUpdater, operator));
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateStatusAtomically(Long productId, Integer status, String operator) {
        productMapper.update(null, new LambdaUpdateWrapper<ProductDO>()
                .eq(ProductDO::getId, productId)
                .set(ProductDO::getStatus, status)
                .set(ProductDO::getUpdater, operator));
    }

    @Transactional(rollbackFor = Exception.class)
    public void addNavAtomically(NavSaveReqVO reqVO, ProductNavDO nav, boolean isOfficial, String operator) {
        ProductNavDO existing = productNavMapper.selectByProductAndDate(reqVO.getProductId(), reqVO.getNavDate().toString());
        if (existing == null) {
            productNavMapper.insert(nav);
        } else {
            boolean existingOfficial = "manual".equals(existing.getSourceCode())
                    || "valuation-file".equals(existing.getSourceCode())
                    || "ofd-05".equals(existing.getSourceCode());
            if (!isOfficial || existingOfficial) {
                throw ErrorCodeConstants.PRODUCT_NAV_DATE_EXISTS.exception();
            }
            int updated = productNavMapper.update(null, new LambdaUpdateWrapper<ProductNavDO>()
                    .eq(ProductNavDO::getId, existing.getId())
                    .and(w -> w.isNull(ProductNavDO::getSourceCode)
                            .or().notIn(ProductNavDO::getSourceCode, "manual", "valuation-file", "ofd-05"))
                    .set(ProductNavDO::getSourceCode, nav.getSourceCode())
                    .set(ProductNavDO::getNav, nav.getNav())
                    .set(ProductNavDO::getNavAcc, nav.getNavAcc())
                    .set(ProductNavDO::getProfit10k, nav.getProfit10k())
                    .set(ProductNavDO::getAnnualized7d, nav.getAnnualized7d())
                    .set(ProductNavDO::getUpdater, operator));
            if (updated == 0) {
                throw ErrorCodeConstants.PRODUCT_NAV_DATE_EXISTS.exception();
            }
        }

        productMapper.update(null, new LambdaUpdateWrapper<ProductDO>()
                .eq(ProductDO::getId, reqVO.getProductId())
                .and(w -> w.isNull(ProductDO::getNavDate).or().le(ProductDO::getNavDate, reqVO.getNavDate()))
                .set(ProductDO::getNav, reqVO.getNav())
                .set(ProductDO::getNavAcc, nav.getNavAcc())
                .set(ProductDO::getNavDate, reqVO.getNavDate())
                .set(reqVO.getProfit10k() != null, ProductDO::getProfit10k, reqVO.getProfit10k())
                .set(reqVO.getAnnualized7d() != null, ProductDO::getAnnualized7d, reqVO.getAnnualized7d())
                .set(ProductDO::getUpdater, operator));
    }

    @Transactional(rollbackFor = Exception.class)
    public void saveRulesAtomically(Long productId, ProductRulesSaveReqVO reqVO,
                                    List<ProductFeeTierDO> feeTiers, boolean replaceFeeTiers, String operator) {
        productMapper.update(null, new LambdaUpdateWrapper<ProductDO>()
                .eq(ProductDO::getId, productId)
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
                .set(ProductDO::getMinEstablishAmount, reqVO.getMinEstablishAmount())
                .set(ProductDO::getMinEstablishHolders, reqVO.getMinEstablishHolders())
                .set(reqVO.getHugeRedeemEnabled() != null, ProductDO::getHugeRedeemEnabled, reqVO.getHugeRedeemEnabled())
                .set(reqVO.getHugeRedeemThreshold() != null, ProductDO::getHugeRedeemThreshold, reqVO.getHugeRedeemThreshold())
                .set(StringUtils.hasText(reqVO.getHugeRedeemPolicy()), ProductDO::getHugeRedeemPolicy, reqVO.getHugeRedeemPolicy())
                .set(reqVO.getQuickRedeemEnabled() != null, ProductDO::getQuickRedeemEnabled, reqVO.getQuickRedeemEnabled())
                .set(reqVO.getQuickRedeemDailyLimit() != null, ProductDO::getQuickRedeemDailyLimit, reqVO.getQuickRedeemDailyLimit())
                .set(reqVO.getQuickRedeemAdvanceMax() != null, ProductDO::getQuickRedeemAdvanceMax, reqVO.getQuickRedeemAdvanceMax())
                .set(reqVO.getQuickRedeemAdvanceBalance() != null, ProductDO::getQuickRedeemAdvanceBalance, reqVO.getQuickRedeemAdvanceBalance())
                .set(ProductDO::getUpdater, operator));

        if (replaceFeeTiers) {
            feeTierMapper.delete(new LambdaQueryWrapper<ProductFeeTierDO>()
                    .eq(ProductFeeTierDO::getProductId, productId));
            for (ProductFeeTierDO entity : feeTiers) {
                feeTierMapper.insert(entity);
            }
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void consumeQuickRedeemPoolAtomically(Long productId, Long amountFen, String operator) {
        int rows = productMapper.deductQuickRedeemPool(productId, amountFen, operator);
        if (rows == 0) {
            throw ErrorCodeConstants.QUICK_REDEEM_POOL_INSUFFICIENT.exception();
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void replenishQuickRedeemPoolAtomically(Long productId, Long amountFen, String operator) {
        productMapper.replenishQuickRedeemPool(productId, amountFen, operator);
    }

    @Transactional(rollbackFor = Exception.class)
    public void markEstablishedAtomically(Long productId, int nextStatus, LocalDate estDate, String operator) {
        productMapper.update(null, new LambdaUpdateWrapper<ProductDO>()
                .eq(ProductDO::getId, productId)
                .set(ProductDO::getStatus, nextStatus)
                .set(ProductDO::getEstDate, estDate)
                .set(ProductDO::getUpdater, operator));
    }

    @Transactional(rollbackFor = Exception.class)
    public void markRaiseFailedAtomically(Long productId, String reason, String operator) {
        int rows = productMapper.update(null, new LambdaUpdateWrapper<ProductDO>()
                .eq(ProductDO::getId, productId)
                .eq(ProductDO::getStatus, ProductDO.STATUS_RAISING)
                .set(ProductDO::getStatus, ProductDO.STATUS_RAISE_FAILED)
                .set(ProductDO::getRaiseFailReason, reason)
                .set(ProductDO::getUpdater, operator));
        if (rows == 0) {
            throw new ServiceException(409, "仅募集中产品可执行募集失败状态推进");
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void markLiquidatingAtomically(Long productId, LocalDate liquidateDate, String reason, String operator) {
        int rows = productMapper.update(null, new LambdaUpdateWrapper<ProductDO>()
                .eq(ProductDO::getId, productId)
                .in(ProductDO::getStatus,
                        ProductDO.STATUS_NORMAL, ProductDO.STATUS_PAUSED,
                        ProductDO.STATUS_LIQUIDATING, ProductDO.STATUS_CLOSED)
                .set(ProductDO::getStatus, ProductDO.STATUS_LIQUIDATING)
                .set(ProductDO::getLiquidateDate, liquidateDate)
                .set(ProductDO::getLiquidateReason, reason)
                .set(ProductDO::getUpdater, operator));
        if (rows == 0) {
            throw new ServiceException(409, "当前产品状态不允许发起清盘");
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void markLiquidatedAtomically(Long productId, LocalDate liquidateDate, String operator) {
        int rows = productMapper.update(null, new LambdaUpdateWrapper<ProductDO>()
                .eq(ProductDO::getId, productId)
                .eq(ProductDO::getStatus, ProductDO.STATUS_LIQUIDATING)
                .set(ProductDO::getStatus, ProductDO.STATUS_LIQUIDATED)
                .set(ProductDO::getLiquidateDate, liquidateDate)
                .set(ProductDO::getScale, 0L)
                .set(ProductDO::getUpdater, operator));
        if (rows == 0) {
            throw new ServiceException(409, "仅清算中产品可推进至已清盘终态");
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateMoneyFundYieldAtomically(Long productId, LocalDate yieldDate,
                                               BigDecimal profit10k, BigDecimal annualized7d, String operator) {
        productMapper.update(null, new LambdaUpdateWrapper<ProductDO>()
                .eq(ProductDO::getId, productId)
                .set(ProductDO::getProfit10k, profit10k)
                .set(ProductDO::getAnnualized7d, annualized7d)
                .set(ProductDO::getNavDate, yieldDate)
                .set(ProductDO::getUpdater, operator));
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
                    .set(ProductNavDO::getUpdater, operator));
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateProductBankAccountsAtomically(Long productId,
                                                    String raiseBankName, String raiseBankAccountNo,
                                                    String raiseBankAccountName, String raiseBankNo,
                                                    String productBankName, String productBankAccountNo,
                                                    String productBankAccountName, String productBankNo,
                                                    String operator) {
        productMapper.update(null, new LambdaUpdateWrapper<ProductDO>()
                .eq(ProductDO::getId, productId)
                .set(StringUtils.hasText(raiseBankName), ProductDO::getRaiseBankName, raiseBankName)
                .set(StringUtils.hasText(raiseBankAccountNo), ProductDO::getRaiseBankAccountNo, raiseBankAccountNo)
                .set(StringUtils.hasText(raiseBankAccountName), ProductDO::getRaiseBankAccountName, raiseBankAccountName)
                .set(StringUtils.hasText(raiseBankNo), ProductDO::getRaiseBankNo, raiseBankNo)
                .set(StringUtils.hasText(productBankName), ProductDO::getProductBankName, productBankName)
                .set(StringUtils.hasText(productBankAccountNo), ProductDO::getProductBankAccountNo, productBankAccountNo)
                .set(StringUtils.hasText(productBankAccountName), ProductDO::getProductBankAccountName, productBankAccountName)
                .set(StringUtils.hasText(productBankNo), ProductDO::getProductBankNo, productBankNo)
                .set(ProductDO::getUpdater, operator));
    }

    @Transactional(rollbackFor = Exception.class)
    public ProductNavDO applyApprovedNavCorrectionAtomically(Long productId, Long existingNavId, LocalDate navDate,
                                                             BigDecimal newNav, BigDecimal resolvedNavAcc,
                                                             int nextVersion, String reason, String op) {
        int updated = productNavMapper.update(null, new LambdaUpdateWrapper<ProductNavDO>()
                .eq(ProductNavDO::getId, existingNavId)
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
                .eq(ProductDO::getId, productId)
                .and(w -> w.isNull(ProductDO::getNavDate).or().le(ProductDO::getNavDate, navDate))
                .set(ProductDO::getNav, newNav)
                .set(ProductDO::getNavAcc, resolvedNavAcc)
                .set(ProductDO::getNavDate, navDate)
                .set(ProductDO::getUpdater, op));
        return productNavMapper.selectById(existingNavId);
    }
}
