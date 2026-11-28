-- ============================================================
-- V9: 号段表与存量数据对齐（修复压测暴露的"重放撞号"缺陷）
--
-- 背景：biz_serial 各前缀行缺失/值落后于业务表存量最大号时，
--       取号会重放已用号并撞唯一键。初始化号段行必须对齐存量。
-- 对齐规则：serial_key = 前缀+当日日期，current_value = 该前缀当日业务表最大流水号。
--   （昨日及更早的号不会被再次发出——发号键含日期，自然按日轮换。）
-- ============================================================

-- SG 申购 / SH 赎回（trade_order，尾 5 位纯数字）
INSERT INTO biz_serial (serial_key, current_value)
SELECT CONCAT('SG', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(order_no, 5) AS UNSIGNED)), 0)
FROM trade_order
WHERE order_no LIKE CONCAT('SG', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(order_no, 5) REGEXP '^[0-9]{5}$'
ON DUPLICATE KEY UPDATE current_value = GREATEST(current_value, VALUES(current_value));

INSERT INTO biz_serial (serial_key, current_value)
SELECT CONCAT('SH', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(order_no, 5) AS UNSIGNED)), 0)
FROM trade_order
WHERE order_no LIKE CONCAT('SH', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(order_no, 5) REGEXP '^[0-9]{5}$'
ON DUPLICATE KEY UPDATE current_value = GREATEST(current_value, VALUES(current_value));

-- JK 缴款 / FK 返款（settlement_bill，尾 4 位）
INSERT INTO biz_serial (serial_key, current_value)
SELECT CONCAT('JK', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(bill_no, 4) AS UNSIGNED)), 0)
FROM settlement_bill
WHERE bill_no LIKE CONCAT('JK', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(bill_no, 4) REGEXP '^[0-9]{4}$'
ON DUPLICATE KEY UPDATE current_value = GREATEST(current_value, VALUES(current_value));

INSERT INTO biz_serial (serial_key, current_value)
SELECT CONCAT('FK', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(bill_no, 4) AS UNSIGNED)), 0)
FROM settlement_bill
WHERE bill_no LIKE CONCAT('FK', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(bill_no, 4) REGEXP '^[0-9]{4}$'
ON DUPLICATE KEY UPDATE current_value = GREATEST(current_value, VALUES(current_value));

-- TA 确认（ta_confirm，尾 4 位）
INSERT INTO biz_serial (serial_key, current_value)
SELECT CONCAT('TA', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(confirm_no, 4) AS UNSIGNED)), 0)
FROM ta_confirm
WHERE confirm_no LIKE CONCAT('TA', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(confirm_no, 4) REGEXP '^[0-9]{4}$'
ON DUPLICATE KEY UPDATE current_value = GREATEST(current_value, VALUES(current_value));

-- FH 分红方案（dividend_plan，尾 3 位）
INSERT INTO biz_serial (serial_key, current_value)
SELECT CONCAT('FH', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(plan_no, 3) AS UNSIGNED)), 0)
FROM dividend_plan
WHERE plan_no LIKE CONCAT('FH', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(plan_no, 3) REGEXP '^[0-9]{3}$'
ON DUPLICATE KEY UPDATE current_value = GREATEST(current_value, VALUES(current_value));

-- C 客户（customer，尾 4 位）/ FA 资金账户（customer_fund_account，尾 4 位）
INSERT INTO biz_serial (serial_key, current_value)
SELECT CONCAT('C', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(customer_no, 4) AS UNSIGNED)), 0)
FROM customer
WHERE customer_no LIKE CONCAT('C', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(customer_no, 4) REGEXP '^[0-9]{4}$'
ON DUPLICATE KEY UPDATE current_value = GREATEST(current_value, VALUES(current_value));

INSERT INTO biz_serial (serial_key, current_value)
SELECT CONCAT('FA', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(account_no, 4) AS UNSIGNED)), 0)
FROM customer_fund_account
WHERE account_no LIKE CONCAT('FA', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(account_no, 4) REGEXP '^[0-9]{4}$'
ON DUPLICATE KEY UPDATE current_value = GREATEST(current_value, VALUES(current_value));
