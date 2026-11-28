package com.sam.invest.dashboard.controller;

import com.sam.invest.common.pojo.CommonResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 临时 DB 诊断端点（P3 压测排查用，admin 权限）。
 */
@Tag(name = "DB 诊断")
@RestController
@RequestMapping("/debug")
@RequiredArgsConstructor
public class DebugDbController {

    private final JdbcTemplate jdbcTemplate;

    @Operation(summary = "DB 实况：实例身份 / biz_serial / SG 订单分布")
    @GetMapping("/db-state")
    public CommonResult<Map<String, Object>> dbState() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("identity", jdbcTemplate.queryForMap(
                "SELECT @@hostname AS hostname, @@port AS port, @@version AS version, DATABASE() AS db, CURRENT_USER() AS currentUser"));
        result.put("bizSerial", jdbcTemplate.queryForList(
                "SELECT serial_key, current_value FROM biz_serial ORDER BY serial_key"));
        result.put("sgOrders", jdbcTemplate.queryForMap(
                "SELECT COUNT(*) AS cnt, MIN(RIGHT(order_no,5)) AS minSeq, MAX(RIGHT(order_no,5)) AS maxSeq "
                        + "FROM trade_order WHERE order_no LIKE 'SG261128%'"));
        result.put("flywayVersion", jdbcTemplate.queryForList(
                "SELECT version, description, success FROM flyway_schema_history ORDER BY installed_rank"));
        List<Map<String, Object>> errors = new ArrayList<>(jdbcTemplate.queryForList(
                "SELECT order_no, status, client_req_id FROM trade_order "
                        + "WHERE order_no LIKE 'SG261128%' AND status = 'CANCELLED' LIMIT 5"));
        result.put("sampleCancelled", errors);
        return CommonResult.success(result);
    }
}
