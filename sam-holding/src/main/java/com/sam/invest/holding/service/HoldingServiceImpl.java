package com.sam.invest.holding.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.dal.mysql.CustomerMapper;
import com.sam.invest.holding.controller.vo.HoldingPageReqVO;
import com.sam.invest.holding.controller.vo.HoldingRespVO;
import com.sam.invest.holding.dal.dataobject.HoldingDO;
import com.sam.invest.holding.dal.dataobject.HoldingLotDO;
import com.sam.invest.holding.dal.mysql.HoldingLotMapper;
import com.sam.invest.holding.dal.mysql.HoldingMapper;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.dal.mysql.ProductMapper;
import com.sam.invest.product.service.FeeRateMatch;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.trade.service.FeeCalculator;
import com.sam.invest.trade.service.port.TradeHoldingPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem;

/**
 * 持仓维护。shares/cost 为唯一事实；市值浮盈查询时计算。
 */
@Service
@RequiredArgsConstructor
public class HoldingServiceImpl implements HoldingService {

    private static final int RATE_SCALE = 2;

    private final HoldingMapper holdingMapper;
    private final HoldingLotMapper lotMapper;
    private final ProductMapper productMapper;
    private final ProductService productService;
    private final FeeCalculator feeCalculator;
    private final CustomerMapper customerMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public HoldingDO lockOrCreateHolding(Long customerId, Long productId) {
        HoldingDO holding = holdingMapper.lockByCustomerProduct(customerId, productId);
        if (holding != null) {
            return holding;
        }
        // 首笔持仓：并发下以 uk_customer_product 兜底，败者重新行锁读取
        ProductDO product = productMapper.selectById(productId);
        HoldingDO fresh = new HoldingDO();
        fresh.setCustomerId(customerId);
        fresh.setProductId(productId);
        fresh.setProductCode(product.getProductCode());
        fresh.setProductName(product.getName());
        fresh.setShares(BigDecimal.ZERO);
        fresh.setFrozenShares(BigDecimal.ZERO);
        fresh.setCostAmount(0L);
        fresh.setDividendMethod(0);
        fresh.setCreator(getUsernameOrSystem());
        fresh.setUpdater(getUsernameOrSystem());
        fresh.setCreateTime(LocalDateTime.now());
        try {
            holdingMapper.insert(fresh);
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            // 并发首建：另一事务已插入，走行锁读取
        }
        return holdingMapper.lockByCustomerProduct(customerId, productId);
    }

    @Override
    public void applyDelta(HoldingDO locked, BigDecimal deltaShares, Long deltaCost) {
        applyDeltaAndUnfreeze(locked, deltaShares, deltaCost, BigDecimal.ZERO);
    }

    @Override
    public void applyDeltaAndUnfreeze(HoldingDO locked, BigDecimal deltaShares, Long deltaCost, BigDecimal unfreezeShares) {
        BigDecimal newShares = locked.getShares().add(deltaShares);
        if (newShares.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalStateException(
                    "持仓份额不足: customerId=" + locked.getCustomerId() + ", productId=" + locked.getProductId());
        }
        BigDecimal curFrozen = locked.getFrozenShares() == null ? BigDecimal.ZERO : locked.getFrozenShares();
        BigDecimal release = unfreezeShares == null || unfreezeShares.compareTo(BigDecimal.ZERO) <= 0
                ? BigDecimal.ZERO : curFrozen.min(unfreezeShares);
        BigDecimal newFrozen = curFrozen.subtract(release).max(BigDecimal.ZERO);
        long newCost = Math.max(0L, (locked.getCostAmount() == null ? 0L : locked.getCostAmount()) + deltaCost);
        String operator = getUsernameOrSystem();
        // 定向列更新，禁止整实体回写
        holdingMapper.update(null, new LambdaUpdateWrapper<HoldingDO>()
                .eq(HoldingDO::getId, locked.getId())
                .set(HoldingDO::getShares, newShares)
                .set(HoldingDO::getFrozenShares, newFrozen)
                .set(HoldingDO::getCostAmount, newCost)
                .set(HoldingDO::getUpdater, operator));
        locked.setShares(newShares);
        locked.setFrozenShares(newFrozen);
        locked.setCostAmount(newCost);
        locked.setUpdater(operator);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addLot(Long customerId, Long productId, String confirmNo, LocalDate bizDate, BigDecimal shares) {
        if (shares == null || shares.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        HoldingLotDO lot = new HoldingLotDO();
        lot.setCustomerId(customerId);
        lot.setProductId(productId);
        lot.setConfirmNo(confirmNo);
        lot.setBizDate(bizDate != null ? bizDate : LocalDate.now());
        lot.setInitialShares(shares);
        lot.setRemainingShares(shares);
        lotMapper.insert(lot);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deductLotForReversal(Long customerId, Long productId, String confirmNo, BigDecimal sharesToRemove) {
        if (sharesToRemove == null || sharesToRemove.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        BigDecimal remainingToDeduct = sharesToRemove;
        List<HoldingLotDO> lots = lotMapper.selectPositiveLotsFifo(customerId, productId);
        // 优先精确匹配被冲正确认号的批次，再按 LIFO（最近批次）扣减余量
        for (HoldingLotDO lot : lots) {
            if (confirmNo != null && confirmNo.equals(lot.getConfirmNo())
                    && remainingToDeduct.compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal take = lot.getRemainingShares().min(remainingToDeduct);
                lotMapper.update(null, new LambdaUpdateWrapper<HoldingLotDO>()
                        .eq(HoldingLotDO::getId, lot.getId())
                        .set(HoldingLotDO::getRemainingShares, lot.getRemainingShares().subtract(take)));
                lot.setRemainingShares(lot.getRemainingShares().subtract(take));
                remainingToDeduct = remainingToDeduct.subtract(take);
            }
        }
        for (int i = lots.size() - 1; i >= 0 && remainingToDeduct.compareTo(BigDecimal.ZERO) > 0; i--) {
            HoldingLotDO lot = lots.get(i);
            if (lot.getRemainingShares().compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            BigDecimal take = lot.getRemainingShares().min(remainingToDeduct);
            lotMapper.update(null, new LambdaUpdateWrapper<HoldingLotDO>()
                    .eq(HoldingLotDO::getId, lot.getId())
                    .set(HoldingLotDO::getRemainingShares, lot.getRemainingShares().subtract(take)));
            remainingToDeduct = remainingToDeduct.subtract(take);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TradeHoldingPort.RedeemFeeEstimate calcOrConsumeRedeemLots(ProductDO product, Long customerId,
                                                                        Long amountFen, BigDecimal redeemShares,
                                                                        LocalDate refDate, boolean commitDeduction) {
        if (amountFen == null || amountFen <= 0 || redeemShares == null || redeemShares.compareTo(BigDecimal.ZERO) <= 0) {
            BigDecimal baseRate = product.getFeeRedeem() == null ? BigDecimal.ZERO : product.getFeeRedeem();
            FeeCalculator.RedeemBreakdown rb = feeCalculator.calcRedeem(amountFen == null ? 0L : amountFen, baseRate);
            return new TradeHoldingPort.RedeemFeeEstimate(baseRate, rb.fee(), rb.payout(), false, "产品默认赎回费率");
        }
        LocalDate effectiveRef = refDate != null ? refDate : LocalDate.now();
        List<HoldingLotDO> lots = lotMapper.selectPositiveLotsFifo(customerId, product.getId());
        long fallbackDays = resolveFallbackHoldingDays(customerId, product.getId(), effectiveRef);
        if (lots.isEmpty()) {
            FeeRateMatch match = productService.resolveRedeemFeeRate(product, fallbackDays);
            FeeCalculator.RedeemBreakdown rb = feeCalculator.calcRedeem(amountFen, match.rate());
            return new TradeHoldingPort.RedeemFeeEstimate(match.rate(), rb.fee(), rb.payout(), match.punitive(), match.remark());
        }

        BigDecimal remainingToTake = redeemShares;
        long allocatedAmountFen = 0L;
        Set<BigDecimal> ratesSeen = new LinkedHashSet<>();
        Set<String> remarksSeen = new LinkedHashSet<>();
        boolean anyPunitive = false;
        long totalFeeFen = 0L;
        FeeRateMatch firstMatch = null;
        String operator = getUsernameOrSystem();

        for (HoldingLotDO lot : lots) {
            if (remainingToTake.compareTo(BigDecimal.ZERO) <= 0) {
                break;
            }
            BigDecimal lotAvail = lot.getRemainingShares();
            if (lotAvail == null || lotAvail.compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            BigDecimal take = lotAvail.min(remainingToTake);
            long holdingDays = Math.max(0L, ChronoUnit.DAYS.between(lot.getBizDate(), effectiveRef));
            FeeRateMatch match = productService.resolveRedeemFeeRate(product, holdingDays);
            if (firstMatch == null) {
                firstMatch = match;
            }
            ratesSeen.add(match.rate());
            remarksSeen.add(match.remark());
            if (match.punitive()) {
                anyPunitive = true;
            }

            BigDecimal nextRemaining = remainingToTake.subtract(take);
            long segAmountFen = nextRemaining.compareTo(BigDecimal.ZERO) <= 0
                    ? Math.max(0L, amountFen - allocatedAmountFen)
                    : Math.min(amountFen - allocatedAmountFen,
                            MoneyUtil.toFen(MoneyUtil.toYuan(amountFen).multiply(take).divide(redeemShares, 2, RoundingMode.HALF_UP)));
            allocatedAmountFen += segAmountFen;
            totalFeeFen += feeCalculator.calcRedeem(segAmountFen, match.rate()).fee();

            if (commitDeduction) {
                BigDecimal left = lotAvail.subtract(take);
                lotMapper.update(null, new LambdaUpdateWrapper<HoldingLotDO>()
                        .eq(HoldingLotDO::getId, lot.getId())
                        .set(HoldingLotDO::getRemainingShares, left)
                        .set(HoldingLotDO::getUpdater, operator));
            }
            remainingToTake = nextRemaining;
        }

        if (remainingToTake.compareTo(BigDecimal.ZERO) > 0) {
            FeeRateMatch fallback = productService.resolveRedeemFeeRate(product, fallbackDays);
            if (firstMatch == null) {
                firstMatch = fallback;
            }
            ratesSeen.add(fallback.rate());
            remarksSeen.add(fallback.remark());
            if (fallback.punitive()) {
                anyPunitive = true;
            }
            long segAmountFen = Math.max(0L, amountFen - allocatedAmountFen);
            totalFeeFen += feeCalculator.calcRedeem(segAmountFen, fallback.rate()).fee();
        }

        if (ratesSeen.size() == 1 && firstMatch != null) {
            FeeCalculator.RedeemBreakdown exact = feeCalculator.calcRedeem(amountFen, firstMatch.rate());
            return new TradeHoldingPort.RedeemFeeEstimate(
                    firstMatch.rate(), exact.fee(), exact.payout(), anyPunitive, firstMatch.remark());
        }
        totalFeeFen = Math.min(amountFen, totalFeeFen);
        long payoutFen = amountFen - totalFeeFen;
        BigDecimal effectiveRate = BigDecimal.valueOf(totalFeeFen)
                .divide(BigDecimal.valueOf(amountFen), 4, RoundingMode.HALF_UP);
        String combinedRemark = (anyPunitive ? "含惩罚性赎回费·" : "多批次FIFO组合费率·")
                + String.join(" / ", remarksSeen);
        if (combinedRemark.length() > 115) {
            combinedRemark = combinedRemark.substring(0, 115);
        }
        return new TradeHoldingPort.RedeemFeeEstimate(effectiveRate, totalFeeFen, payoutFen, anyPunitive, combinedRemark);
    }

    /** 历史持仓无明细批次或批次回溯不足时，优先按持仓建仓日估算持有自然日，避免老份额误触短期惩罚费率 */
    private long resolveFallbackHoldingDays(Long customerId, Long productId, LocalDate effectiveRef) {
        HoldingDO holding = holdingMapper.selectByCustomerAndProduct(customerId, productId);
        if (holding != null && holding.getCreateTime() != null) {
            return Math.max(0L, ChronoUnit.DAYS.between(holding.getCreateTime().toLocalDate(), effectiveRef));
        }
        return 0L;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void applyChange(Long customerId, Long productId, BigDecimal deltaShares, Long deltaCost) {
        HoldingDO locked = lockOrCreateHolding(customerId, productId);
        applyDelta(locked, deltaShares, deltaCost);
    }

    @Override
    public PageResult<HoldingRespVO> getHoldingPage(Long customerId, Long productId, int pageNo, int pageSize) {
        HoldingPageReqVO req = new HoldingPageReqVO();
        req.setCustomerId(customerId);
        req.setProductId(productId);
        req.setPageNo(pageNo);
        req.setPageSize(pageSize);
        return getHoldingPage(req);
    }

    @Override
    public PageResult<HoldingRespVO> getHoldingPage(HoldingPageReqVO reqVO) {
        HoldingPageReqVO normalized = new HoldingPageReqVO();
        int pageNo = reqVO != null && reqVO.getPageNo() > 0 ? reqVO.getPageNo() : 1;
        int pageSize = reqVO != null && reqVO.getPageSize() > 0 ? reqVO.getPageSize() : 10;
        if (reqVO != null) {
            normalized.setCustomerId(reqVO.getCustomerId());
            normalized.setProductId(reqVO.getProductId());
            normalized.setCustomerKeyword(trimToNull(reqVO.getCustomerKeyword()));
            normalized.setProductCode(trimToNull(reqVO.getProductCode()));
            normalized.setProductName(trimToNull(reqVO.getProductName()));
            normalized.setMinShares(reqVO.getMinShares());
            normalized.setMaxShares(reqVO.getMaxShares());
            normalized.setMinProfit(reqVO.getMinProfit());
            normalized.setMaxProfit(reqVO.getMaxProfit());
            normalized.setMinProfitRate(reqVO.getMinProfitRate());
            normalized.setMaxProfitRate(reqVO.getMaxProfitRate());
        }
        // 数据库真分页，SQL 层按最新净值联动筛选市值浮盈，禁止全表加载内存切片
        IPage<HoldingDO> page = holdingMapper.selectHoldingPage(new Page<>(pageNo, pageSize), normalized);
        return PageResult.of(page.getTotal(), toVOs(page.getRecords()));
    }

    private static String trimToNull(String val) {
        return StringUtils.hasText(val) ? val.trim() : null;
    }

    @Override
    public List<HoldingRespVO> getHoldingsByCustomer(Long customerId) {
        return toVOs(holdingMapper.selectList(new LambdaQueryWrapper<HoldingDO>()
                .eq(HoldingDO::getCustomerId, customerId)
                .orderByAsc(HoldingDO::getProductCode)));
    }

    @Override
    public List<HoldingRespVO> getHoldingsByProduct(Long productId) {
        return toVOs(holdingMapper.selectList(new LambdaQueryWrapper<HoldingDO>()
                .eq(HoldingDO::getProductId, productId)
                .orderByAsc(HoldingDO::getCustomerId)));
    }

    @Override
    public List<HoldingDO> getAllHoldings() {
        return holdingMapper.selectList(null);
    }

    @Override
    public List<HoldingDO> listPositiveHoldingsByProductAfterId(Long productId, Long afterId, int limit) {
        return holdingMapper.selectPositiveByProductAfterId(productId, afterId, limit);
    }

    @Override
    public List<Map<String, Object>> findHoldingLedgerDiffs() {
        return holdingMapper.findHoldingLedgerDiffs();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateDividendMethod(Long customerId, Long productId, Integer dividendMethod) {
        HoldingDO locked = lockOrCreateHolding(customerId, productId);
        int target = Integer.valueOf(1).equals(dividendMethod) ? 1 : 0;
        holdingMapper.update(null, new LambdaUpdateWrapper<HoldingDO>()
                .eq(HoldingDO::getId, locked.getId())
                .set(HoldingDO::getDividendMethod, target)
                .set(HoldingDO::getUpdater, getUsernameOrSystem()));
    }

    @Override
    public BigDecimal sumProductTotalShares(Long productId) {
        BigDecimal total = holdingMapper.sumTotalSharesByProduct(productId);
        return total == null ? BigDecimal.ZERO : total;
    }

    private List<HoldingRespVO> toVOs(List<HoldingDO> holdings) {
        if (holdings.isEmpty()) {
            return List.of();
        }
        List<Long> productIds = holdings.stream().map(HoldingDO::getProductId).distinct().toList();
        Map<Long, ProductDO> products = productMapper.selectList(new LambdaQueryWrapper<ProductDO>()
                        .in(ProductDO::getId, productIds)).stream()
                .collect(Collectors.toMap(ProductDO::getId, Function.identity()));
        List<Long> customerIds = holdings.stream().map(HoldingDO::getCustomerId).distinct().toList();
        Map<Long, CustomerDO> customers = customerMapper.selectList(new LambdaQueryWrapper<CustomerDO>()
                        .in(CustomerDO::getId, customerIds)).stream()
                .collect(Collectors.toMap(CustomerDO::getId, Function.identity()));

        List<HoldingRespVO> result = new ArrayList<>(holdings.size());
        for (HoldingDO holding : holdings) {
            HoldingRespVO vo = new HoldingRespVO();
            vo.setId(holding.getId());
            vo.setCustomerId(holding.getCustomerId());
            CustomerDO customer = customers.get(holding.getCustomerId());
            vo.setCustomerName(customer != null ? customer.getName() : String.valueOf(holding.getCustomerId()));
            vo.setProductId(holding.getProductId());
            vo.setProductCode(holding.getProductCode());
            vo.setProductName(holding.getProductName());
            BigDecimal totalShares = holding.getShares() == null ? BigDecimal.ZERO : holding.getShares();
            BigDecimal frozenShares = holding.getFrozenShares() == null ? BigDecimal.ZERO : holding.getFrozenShares();
            vo.setShares(totalShares);
            vo.setFrozenShares(frozenShares);
            vo.setAvailableShares(totalShares.subtract(frozenShares).max(BigDecimal.ZERO));
            vo.setCostAmount(holding.getCostAmount());
            vo.setDividendMethod(holding.getDividendMethod() == null ? 0 : holding.getDividendMethod());
            ProductDO product = products.get(holding.getProductId());
            BigDecimal nav = product != null ? product.getNav() : BigDecimal.ZERO;
            vo.setNav(nav);
            Long marketValue = MoneyUtil.toFen(holding.getShares().multiply(nav));
            vo.setMarketValue(marketValue);
            Long profit = marketValue - holding.getCostAmount();
            vo.setProfit(profit);
            if (holding.getCostAmount() != null && holding.getCostAmount() > 0) {
                vo.setProfitRate(BigDecimal.valueOf(profit)
                        .divide(BigDecimal.valueOf(holding.getCostAmount()), 8, RoundingMode.HALF_UP)
                        .multiply(BigDecimal.valueOf(100)).setScale(RATE_SCALE, RoundingMode.HALF_UP));
            } else {
                vo.setProfitRate(BigDecimal.ZERO);
            }
            result.add(vo);
        }
        return result;
    }
}
