package com.sam.invest.ta.service;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 外接中登 / TA 机构报盘联调配置。
 */
@Data
@Component
@ConfigurationProperties(prefix = "sam.ta.external")
public class ExternalTaProperties {

    private boolean enabled = false;
    private String endpointUrl = "";
    private String merchantId = "SAM001";
    private String hmacSecret = "";
    private int timeoutSeconds = 15;
}
