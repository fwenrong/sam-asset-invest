package com.sam.invest.product.nav;

import com.sam.invest.product.dal.dataobject.ProductDO;

import java.time.LocalDate;
import java.util.List;

/**
 * 可配置单渠道净值适配器契约。
 */
public interface NavChannel extends NavSource {

    /** 渠道展示名称 */
    String displayName();

    /** 是否在当前配置下启用 */
    boolean isEnabled();

    /** 接口地址或数据源位置描述（仅展示用，不含密钥） */
    String endpoint();

    /**
     * 拉取并区分「外部源识别该产品但无更新」与「外部源无此产品/请求失败」。
     */
    default FetchOutcome fetchOutcome(ProductDO product, LocalDate lastNavDate) {
        List<NavPoint> points = fetchAfter(product, lastNavDate);
        return new FetchOutcome(!points.isEmpty(), points, null);
    }

    /**
     * 单渠道拉取结果。
     *
     * @param fundRecognized true 表示数据源中存在该基金记录（即使无更晚交易日数据，也无需降级）
     * @param points         已按日期升序排列、严格晚于 lastNavDate 的有效交易日净值点
     * @param error          异常原因（成功时为 null）
     */
    record FetchOutcome(boolean fundRecognized, List<NavPoint> points, String error) {
        public static FetchOutcome ok(boolean recognized, List<NavPoint> points) {
            return new FetchOutcome(recognized, points == null ? List.of() : points, null);
        }

        public static FetchOutcome fail(String error) {
            return new FetchOutcome(false, List.of(), error);
        }
    }
}
