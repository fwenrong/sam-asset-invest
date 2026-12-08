package com.sam.invest.product.nav;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.product.controller.vo.NavSaveReqVO;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.dal.mysql.ProductMapper;
import com.sam.invest.product.enums.ErrorCodeConstants;
import com.sam.invest.product.service.ProductService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 净值同步服务：通过多渠道聚合源 {@link CompositeNavSource} 拉取真实净值或估值表并落库。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NavSyncService {

    private final ProductMapper productMapper;
    private final CompositeNavSource compositeNavSource;
    private final SamNavProperties navProperties;
    private final ProductService productService;

    public Map<String, Object> sync(Long productId) {
        return sync(productId, null);
    }

    /**
     * 按配置或指定渠道同步净值。
     *
     * @param productId 为空时同步全部非清算产品
     * @param channel   指定单渠道编码（eastmoney/danjuan/sina/valuation-file/mock），为空则按系统配置 {@code sam.nav.provider} 路由
     */
    public Map<String, Object> sync(Long productId, String channel) {
        List<ProductDO> products = productId != null
                ? List.of(productService.getValidProduct(productId))
                : productMapper.selectList(new LambdaQueryWrapper<ProductDO>()
                        .ne(ProductDO::getStatus, 2));

        int synced = 0;
        int skipped = 0;
        int failed = 0;
        Map<String, Integer> channelHits = new LinkedHashMap<>();
        List<Map<String, Object>> details = new ArrayList<>();

        for (ProductDO product : products) {
            try {
                String requestedSource = StringUtils.hasText(channel) ? channel : navProperties.getProvider();
                CompositeNavSource.TraceResult trace =
                        compositeNavSource.fetchWithTrace(product, "valuation-file".equalsIgnoreCase(requestedSource)
                                ? null : product.getNavDate(), channel);
                channelHits.merge(trace.usedChannel(), 1, Integer::sum);

                if (trace.points().isEmpty()) {
                    boolean allFailed = !trace.recognized() && !trace.channelErrors().isEmpty();
                    if (allFailed) {
                        failed++;
                        log.warn("[navSync] code={} all tried channels failed: {}", product.getProductCode(), trace.channelErrors());
                    } else {
                        skipped++;
                    }
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("productCode", product.getProductCode());
                    item.put("productName", product.getName());
                    item.put("usedChannel", trace.usedChannel());
                    item.put("recognized", trace.recognized());
                    item.put("syncedPoints", 0);
                    item.put("triedChannels", trace.triedChannels());
                    if (!trace.channelErrors().isEmpty()) {
                        item.put("errors", trace.channelErrors());
                    }
                    details.add(item);
                    continue;
                }
                int productSynced = 0;
                for (NavPoint point : trace.points()) {
                    NavSaveReqVO reqVO = new NavSaveReqVO();
                    reqVO.setProductId(product.getId());
                    reqVO.setNavDate(point.navDate());
                    reqVO.setNav(point.nav());
                    reqVO.setNavAcc(point.navAcc());
                    reqVO.setProfit10k(point.profit10k());
                    reqVO.setAnnualized7d(point.annualized7d());
                    try {
                        productService.addNav(reqVO, trace.usedChannel());
                        synced++;
                        productSynced++;
                    } catch (ServiceException dupOrCalendar) {
                        if (isSkippableSyncException(dupOrCalendar.getMessage())) {
                            // 已存在的净值日或非交易日不计作失败
                            log.debug("[navSync] skip {} @ {}: {}", product.getProductCode(), point.navDate(), dupOrCalendar.getMessage());
                        } else {
                            throw dupOrCalendar;
                        }
                    }
                }
                if (productSynced == 0) {
                    skipped++;
                }
                details.add(Map.of(
                        "productCode", product.getProductCode(),
                        "productName", product.getName(),
                        "usedChannel", trace.usedChannel(),
                        "recognized", trace.recognized(),
                        "syncedPoints", productSynced,
                        "triedChannels", trace.triedChannels()
                ));
            } catch (Exception ex) {
                if (isSkippableSyncException(ex.getMessage())) {
                    skipped++;
                } else {
                    failed++;
                    log.warn("[navSync] productId={} code={} failed: {}", product.getId(), product.getProductCode(), ex.getMessage());
                }
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("source", StringUtils.hasText(channel) ? channel.trim().toLowerCase() : navProperties.getProvider());
        result.put("synced", synced);
        result.put("skipped", skipped);
        result.put("failed", failed);
        result.put("channelHits", channelHits);
        result.put("details", details);
        return result;
    }

    public Map<String, Object> getChannelsOverview() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("provider", navProperties.getProvider());
        map.put("channels", navProperties.getChannels());
        map.put("fallbackToMock", navProperties.isFallbackToMock());
        map.put("timeoutSeconds", navProperties.getTimeoutSeconds());
        map.put("valuationFileEnabled", navProperties.getValuationFile().isEnabled());
        map.put("valuationFileLocation", navProperties.getValuationFile().getLocation());
        map.put("items", compositeNavSource.describeChannels());
        return map;
    }

    public Map<String, Object> updateChannelConfig(String provider, List<String> channels, Boolean fallbackToMock,
                                                    Boolean valuationFileEnabled, String valuationFileLocation) {
        if (StringUtils.hasText(provider)) {
            navProperties.setProvider(provider.trim().toLowerCase());
        }
        if (channels != null && !channels.isEmpty()) {
            navProperties.setChannels(channels.stream()
                    .filter(StringUtils::hasText)
                    .map(s -> s.trim().toLowerCase())
                    .toList());
        }
        if (fallbackToMock != null) {
            navProperties.setFallbackToMock(fallbackToMock);
        }
        if (valuationFileEnabled != null) {
            navProperties.getValuationFile().setEnabled(valuationFileEnabled);
        }
        if (valuationFileLocation != null) {
            navProperties.getValuationFile().setLocation(valuationFileLocation.trim());
        }
        return getChannelsOverview();
    }

    private boolean isSkippableSyncException(String msg) {
        if (msg == null) {
            return false;
        }
        return msg.contains(ErrorCodeConstants.PRODUCT_NAV_DATE_EXISTS.getMsg())
                || msg.contains(ErrorCodeConstants.PRODUCT_NAV_NOT_TRADING_DAY.getMsg());
    }
}
