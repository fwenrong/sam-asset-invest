package com.sam.invest.product.nav;

import com.sam.invest.product.dal.dataobject.ProductDO;

import java.util.List;

/**
 * 净值数据源适配层。
 *
 * <p>生产接入方式：实现本接口注册为 Spring Bean（如「托管行估值表 FTP」「Wind/恒生接口」），
 * 通过配置选择启用数据源；同步服务 {@code NavSyncService} 流程不变，仅替换数据源实现。
 * MVP 阶段内置 {@link MockNavSource}（模拟估值源）验证整条链路。
 */
public interface NavSource {

    /** 数据源名称 */
    String name();

    /**
     * 拉取给定产品在 lastNavDate 之后的净值序列（通常 0~1 条）。
     * 返回空列表表示该源暂无新净值。
     */
    List<NavPoint> fetchAfter(ProductDO product, java.time.LocalDate lastNavDate);
}
