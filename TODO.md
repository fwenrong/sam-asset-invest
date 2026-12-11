# SAM 实时投资交易系统生产待办清单（TODO）

> 按生产上线风险与资金安全影响划分为 `P0（阻断上线）`、`P1（运营必需）`、`P2（体验与观测增强）`。

## P0（生产阻断级 — 资金安全、账务一致性与合规底线）

- [x] **P0-1：双人复核（Maker-Checker）与组织/产品线数据权限隔离**
  - 建立通用复核中心（`approval_policy`、`approval_request`），覆盖高风险人工与资金动作：`PAYOUT_RELEASE`（大额/高风险赎回出款放行）、`MANUAL_ARRIVAL_RESOLVE`（未达账/错账人工认领）、`NAV_CORRECTION`（正式净值更正）、`TA_REVERSAL_ADJUST`（TA 错账冲正）、`BANK_ACCOUNT_CHANGE`（客户/产品收付款银行账户变更）、`DIVIDEND_LARGE_PAY`（大额分红派息发放）。
  - 强制经办人与复核人分离（Maker != Checker，包括 `super_admin` 亦不可自审），保留操作原因、变更前后 JSON 快照（`before_value` / `after_value`）并同步写入操作审计日志。
  - 增加 `org_code`、`data_scope`（`ALL` / `ORG` / `SELF`）及 `scope_product_types` 数据权限隔离，拦截跨机构、跨责任范围与越权产品线的查询与写操作。
- [x] **P0-2：正式净值更正（NAV Correction）与关联订单差额重算**
  - `product_nav` 增加版本号 `version`、更正标记 `corrected_flag`、更正原因 `correction_reason` 与历史更正台账 `product_nav_correction`。
  - 正式净值更正强制走 Maker-Checker `NAV_CORRECTION` 审批；试算预览（`/correct/preview`）精准展示受影响订单数及估算份额/金额差额。
  - 复核通过后按 `nav_date` 自动重算关联未冲正 `ta_confirm`（含申购固定净额重算份额、金额赎回重算份额、份额赎回重算应退/补资金、红利再投资重算份额），持仓行加锁更新份额/批次并记录台账差额，确保日终核对 `dailyCheck` 零差异；对已放款赎回自动生成补款入账或合规回扣。
- [x] **P0-3：真实生产银行网关与实名认证适配器接入（含外接 TA 报文联调与每日持仓快照）**
  - 在现有 `BankGatewayAdapter` / `BankCardVerifyPort` 上接入银企直联协议能力（RSA-SHA256 / HMAC-SHA256 双向签名验签、`/statements` 对账文件自动拉取与勾兑、`/readiness` 就绪体检、`X-Sam-Nonce` + Redis 回调防重放）。
  - 生产配置默认 `sam.gateway.allow-mock: false` 禁止 `MockBankChannel` 接管真实划款；外接 TA 补充 OFD `03` 分红报盘导出、`04` 持仓核对与 `01 -> /ofd/apply -> 02` 签名闭环联调；新增 `holding_daily_snapshot` 表与日终 `HOLDING_SNAPSHOT` 持仓快照步骤（18:10）。
- [x] **P0-4：合规留痕归档、风控证据快照与备份演练**
  - 下单时持久化触发的风险测评/适当性匹配与费率规则版本证据（`trade_order.risk_evidence_json`）；关键人工调账、双人复核与对账处理单据形成不可篡改审计链路。
  - 建立 MySQL + Redis 定时备份与异地恢复演练脚本（`scripts/backup-restore-drill.ps1` / `.sh`，含 SHA-256 校验、隔离建库恢复及持仓-台账零差异核对）。

## P1（运营与监控增强）

- [ ] **P1-1：交易实时推送（WebSocket / SSE）与断线补拉机制**
  - 为交易工作台、清算放行台、TA 确认台与复核待办角标接入 SSE/WebSocket 推送，断线重连后按游标补拉状态变更事件，解决乱序与遗漏。
- [ ] **P1-2：中登 / 外接 TA 报盘完整版与产品募集期/封闭期全生命周期规则**
  - 完善标准 OFD 索引/申赎/分红/对账全字段解析与差异自动回盘，支持产品发行期认购、最低成立规模校验、封闭期锁定与巨额赎回按比例/顺延配置。
- [ ] **P1-3：每日管理费/托管费/销售服务费计提自动账务核算**
  - 按每日实际持仓市值、日切费率及计提天数完成计提凭证落表与产品应计费用台账对账。

## P2（可观测性与工程化）

- [x] **P2-1：Actuator / Prometheus 指标与健康探针**
  - 引入 `spring-boot-starter-actuator` 与 `micrometer-registry-prometheus`，暴露 `/actuator/health`（含 `samBusiness` 探针）及 Prometheus 业务指标（`sam_approval_pending`、`sam_gateway_processing`、`sam_reconcile_discrepancies_open`、`sam_trade_orders_active`）。
- [x] **P2-2：全链路 MDC TraceId 与单元测试/CI 自动化门禁**
  - `TraceIdFilter` 为 HTTP 请求自动生成或透传 `X-Trace-Id` 并写入 SLF4J MDC；在 `.github/workflows/ci.yml` 中纳入 JUnit 5 核心单元单测（含金额、费率、加解密与双人复核规则）、Flyway/密钥静态扫描与前端 `npm run build` 门禁。
