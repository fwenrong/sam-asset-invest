package com.sam.invest.server;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 投资交易管理系统启动入口。业务模块在 com.sam.invest 下的独立包中，需扩大扫描范围。
 */
@SpringBootApplication(scanBasePackages = "com.sam.invest")
@MapperScan("com.sam.invest.**.dal.mysql")
public class InvestServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(InvestServerApplication.class, args);
    }
}
