package com.sam.invest.product.nav;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 多渠道净值/行情源配置（prefix = sam.nav）。
 *
 * <p>支持单渠道直连或 {@code composite} 多渠道按优先级自动主备切换：
 * 东方财富（天天基金） → 蛋卷基金 → 新浪财经 → 外部估值表 CSV → 可选本地 mock 兜底。
 */
@Data
@Component
@ConfigurationProperties(prefix = "sam.nav")
public class SamNavProperties {

    /**
     * 主路由策略：composite（按 channels 优先级主备切换） | eastmoney | danjuan | sina | valuation-file | mock
     */
    private String provider = "composite";

    /**
     * composite 模式下按优先级依次尝试的渠道编码列表
     */
    private List<String> channels = new ArrayList<>(List.of("eastmoney", "danjuan", "sina"));

    /**
     * 当所有已启用外部行情渠道均无该产品数据（如演示虚构代码 9xxxxx）时是否回退 mock 源；
     * 生产环境应在 application-prod.yaml 设为 false。
     */
    private boolean fallbackToMock = true;

    /**
     * 演示/虚构产品代码前缀（默认 9，对应 9xxxxx 演示产品段）：在 composite 模式下
     * 若开启 fallbackToMock，则跳过外网公募行情接口直接走估值表或 mock，避免无效超时。
     */
    private boolean skipExternalMarketsForDemoPrefix = true;

    /** 单个外部行情 HTTP 请求超时时间（秒） */
    private int timeoutSeconds = 8;

    /** 是否自动识别系统/环境变量 HTTP(S)_PROXY 代理（默认 true；显式配置 proxyHost 时优先生效） */
    private boolean autoProxy = true;
    private String proxyHost = "";
    private Integer proxyPort;

    /** 初次同步（无历史净值时）最多回溯的自然日天数，避免一次性灌入数年全量历史 */
    private int initialLookbackDays = 30;

    private ChannelEndpoint eastmoney = new ChannelEndpoint(
            true,
            "https://api.fund.eastmoney.com/f10/lsjz",
            "http://fundf10.eastmoney.com/",
            20
    );

    private ChannelEndpoint danjuan = new ChannelEndpoint(
            true,
            "https://danjuanfunds.com/djapi/fund/nav/history",
            "https://danjuanfunds.com/",
            20
    );

    private ChannelEndpoint sina = new ChannelEndpoint(
            true,
            "https://stock.finance.sina.com.cn/fundInfo/api/openapi.php/CaihuiFundInfoService.getNav",
            "https://finance.sina.com.cn/",
            20
    );

    private ValuationFileConfig valuationFile = new ValuationFileConfig();

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ChannelEndpoint {
        private boolean enabled = true;
        private String baseUrl;
        private String referer;
        private int pageSize = 20;
    }

    @Data
    public static class ValuationFileConfig {
        private boolean enabled = false;
        /** 托管行估值表 CSV 目录、单文件路径或 http(s):// 接口地址 */
        private String location = "";
    }
}
