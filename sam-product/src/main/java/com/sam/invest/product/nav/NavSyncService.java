package com.sam.invest.product.nav;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.dal.mysql.ProductMapper;
import com.sam.invest.product.controller.vo.NavSaveReqVO;
import com.sam.invest.product.enums.ErrorCodeConstants;
import com.sam.invest.product.service.ProductService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 净值同步服务：从 NavSource 拉取净值并落库（复用 ProductService.addNav 的唯一约束与回写逻辑）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NavSyncService {

    private final ProductMapper productMapper;
    private final NavSource navSource;
    private final ProductService productService;

    /**
     * 同步净值。
     *
     * @param productId 为空时同步全部非清算产品
     * @return synced / skipped / failed 计数与数据源名
     */
    public Map<String, Object> sync(Long productId) {
        List<ProductDO> products = productId != null
                ? List.of(productService.getValidProduct(productId))
                : productMapper.selectList(new LambdaQueryWrapper<ProductDO>()
                        .ne(ProductDO::getStatus, 2));

        int synced = 0;
        int skipped = 0;
        int failed = 0;
        for (ProductDO product : products) {
            try {
                List<NavPoint> points = navSource.fetchAfter(product, product.getNavDate());
                if (points.isEmpty()) {
                    skipped++;
                    continue;
                }
                for (NavPoint point : points) {
                    NavSaveReqVO reqVO = new NavSaveReqVO();
                    reqVO.setProductId(product.getId());
                    reqVO.setNavDate(point.navDate());
                    reqVO.setNav(point.nav());
                    reqVO.setNavAcc(point.navAcc());
                    productService.addNav(reqVO);
                    synced++;
                }
            } catch (Exception ex) {
                // 重复净值日等业务冲突按跳过计；其余记失败并留日志
                if (ex.getMessage() != null && ex.getMessage().contains(ErrorCodeConstants.PRODUCT_NAV_DATE_EXISTS.getMsg())) {
                    skipped++;
                } else {
                    failed++;
                    log.warn("[navSync] productId={} failed: {}", product.getId(), ex.getMessage());
                }
            }
        }
        Map<String, Object> result = new HashMap<>();
        result.put("source", navSource.name());
        result.put("synced", synced);
        result.put("skipped", skipped);
        result.put("failed", failed);
        return result;
    }
}
