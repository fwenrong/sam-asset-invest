package com.sam.invest.holding.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.dal.mysql.CustomerMapper;
import com.sam.invest.holding.controller.vo.HoldingRespVO;
import com.sam.invest.holding.dal.dataobject.HoldingDO;
import com.sam.invest.holding.dal.mysql.HoldingMapper;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.dal.mysql.ProductMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
    private final ProductMapper productMapper;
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
        fresh.setCostAmount(0L);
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
        BigDecimal newShares = locked.getShares().add(deltaShares);
        if (newShares.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalStateException(
                    "持仓份额不足: customerId=" + locked.getCustomerId() + ", productId=" + locked.getProductId());
        }
        long newCost = locked.getCostAmount() + deltaCost;
        String operator = getUsernameOrSystem();
        // 定向列更新，禁止整实体回写
        holdingMapper.update(null, new LambdaUpdateWrapper<HoldingDO>()
                .eq(HoldingDO::getId, locked.getId())
                .set(HoldingDO::getShares, newShares)
                .set(HoldingDO::getCostAmount, newCost)
                .set(HoldingDO::getUpdater, operator));
        locked.setShares(newShares);
        locked.setCostAmount(newCost);
        locked.setUpdater(operator);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void applyChange(Long customerId, Long productId, BigDecimal deltaShares, Long deltaCost) {
        HoldingDO locked = lockOrCreateHolding(customerId, productId);
        applyDelta(locked, deltaShares, deltaCost);
    }

    @Override
    public PageResult<HoldingRespVO> getHoldingPage(Long customerId, Long productId, int pageNo, int pageSize) {
        // 数据库真分页，禁止全表加载内存后 subList 切片
        Page<HoldingDO> page = holdingMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<HoldingDO>()
                        .eq(customerId != null, HoldingDO::getCustomerId, customerId)
                        .eq(productId != null, HoldingDO::getProductId, productId)
                        .orderByAsc(HoldingDO::getCustomerId, HoldingDO::getProductCode));
        return PageResult.of(page.getTotal(), toVOs(page.getRecords()));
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
            vo.setShares(holding.getShares());
            vo.setCostAmount(holding.getCostAmount());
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
