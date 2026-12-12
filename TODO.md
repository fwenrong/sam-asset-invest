# SAM 实时投资交易系统生产待办清单（TODO）

> 按生产上线风险与资金安全影响划分为 `P0（阻断上线）`、`P1（运营必需）`、`P2（体验与观测增强）`。

## P0（生产阻断级 — 资金安全、账务一致性与合规底线）

- [x] **P0-1：双人复核（Maker-Checker）与组织/产品线数据权限隔离**
  - 建立通用复核中心（`approval_policy`、`approval_request`），覆盖高风险人工与资金动作：`PAYOUT_RELEASE`、`MANUAL_ARRIVAL_RESOLVE`、`NAV_CORRECTION`、`TA_REVERSAL_ADJUST`、`BANK_ACCOUNT_CHANGE`、`DIVIDEND_LARGE_PAY`。
  - 强制经办人与复核人分离（Maker != Checker），保留操作原因、变更前后 JSON 快照（`before_value` / `after_value`）并写入操作审计日志；增加 `org_code`、`data_scope`（`ALL` / `ORG` / `SELF`）与 `scope_product_types` 隔离。
- [x] **P0-2：正式净值更正（NAV Correction）与关联订单差额重算**
  - `product_nav` 增加版本号 `version`、更正标记 `corrected_flag`、更正原因 `correction_reason` 与历史更正台账 `product_nav_correction`。
  - 正式净值更正强制走 Maker-Checker `NAV_CORRECTION` 审批；复核通过后重算关联未冲正 `ta_confirm`，持仓加锁更新并保持日终 `dailyCheck` 零差异。
- [x] **P0-3：真实生产银行网关与实名认证适配器接入（含外接 TA 报文联调与每日持仓快照）**
  - 接入银企直联协议能力（RSA-SHA256 / HMAC-SHA256 双向签名验签、`/statements` 对账文件自动拉取与勾兑、`/readiness` 就绪体检、`X-Sam-Nonce` + Redis 回调防重放）。
  - 生产配置默认 `sam.gateway.allow-mock: false`；外接 TA 补充 OFD `03` 分红报盘、`04` 持仓核对与 `01 -> /ofd/apply -> 02` 签名闭环；新增 `holding_daily_snapshot` 表与日终 `HOLDING_SNAPSHOT` 步骤（18:10）。
- [x] **P0-4：合规留痕归档、风控证据快照与备份演练**
  - 下单持久化风控/适当性/费率版本证据（`trade_order.risk_evidence_json`）；建立 MySQL + Redis 备份与异地恢复演练脚本（`scripts/backup-restore-drill.ps1` / `.sh`）。

## P1（运营必需 — 业务闭环与待完善功能缺口）

- [x] **P1-1：交易实时推送（SSE）与盘中异常监控台（含断线游标补拉）**
  - 基于持久化游标表 `sys_realtime_event` 与 `SseEmitter` 实现 `/realtime/stream` 与 `/realtime/pull`，串联交易、清算、TA、复核、风控与告警；新增 `/monitor/intraday` 与 `/monitor/scan` 盘中异常监控台。
- [ ] **P1-2：中登 / 外接 TA 完整标准协议与产品全生命周期完善**
  - *已完成部分*：
    1. 产品募集成立最低门槛校验（`min_establish_amount` / `min_establish_holders`）、日终到期自动判断（`EodBatchJob` 17:45 `RAISE_SETTLE`）、**募集失败自动撤单解冻与已缴款本息全额退款**（`status=5` 终态留痕与 `RAISE_FAIL_REFUND` 资金台账零差异）；
    2. **二阶段产品清盘流程**：一阶段冻结为清算中（`status=2`）并自动清理未缴款/待确认单 -> 在途阻塞校验与试算预览 -> 经 `PRODUCT_LIQUIDATE` 双人复核批准后按持仓户清零份额、写入 `biz_type=9` 确认与台账并生成清盘返款单（`source_type=3`、`LIQUIDATE_INFLOW`），完成后归档为 `status=6（已清盘）`；
    3. `OfdExchangeServiceImpl` 简版/管道符 `01/02/03/04` 报文与 HTTP `/ofd/apply` 签名联调，以及巨额赎回（`DEFER`/`PRORATA`/`CANCEL`）。
  - *仍缺口*：
    1. 中登标准定长 ASCII/GBK 报盘与索引文件（`OFDINDEX`）、账户类报文（基金/交易账户开/销户）、参数类报文（`05`/`06` 净值与分红下发）及 **SFTP/前置机定时自动收发**。
- [ ] **P1-3：产品费用财务划付闭环与销售服务费/货基结转/红利税细节**
  - *已实现部分*：`TaServiceImpl.accrueProductFees` 与 `EodBatchJob`（18:15）已按日持仓规模/365 自动计提管理费与托管费写入 `product_fee_accrual`（`ACCRUED`）；货币基金每日万份收益结转台账 `money_fund_accrual` 已落地并有前后端查询与手工结转。
  - *仍缺口*：
    1. 增加**销售服务费**（C 类份额按日计提），并增加按月/季汇总 `product_fee_accrual` **生成应付管理费/托管费划款清算单（`ACCRUED -> SETTLED`）及产品专户出账核销**；历史补跑需改用 `holding_daily_snapshot` 时点份额而非当前总份额；
    2. 货币基金**按月自动结转未付收益**与**全额赎回自动结转当期未付收益**；
    3. 权益分红**个人/机构红利所得税代扣代缴**与**除息日（XD）产品净值扣减校核**。
- [x] **P1-4：可运营的风控规则版本、黑名单与交易证据留存**
  - 新增 `risk_rule_version`、`risk_blacklist` 与不可篡改 `trade_risk_evidence`（含 SHA-256 完整性校验），申购/转换/定投全入口联合生效。
- [x] **P1-5：告警通知与对账单/凭证导出中心**
  - 新增 `alert_rule` / `alert_record`（冷却去重、SSE 实时推送与 HMAC 签名 Webhook）与统一导出中心 `/export/**`（`export_record` SHA-256 审计台账）。
- [ ] **P1-6：生产真实银行/三方认证通道接入替换与跨日退票全自动冲正**
  - 协议适配骨架（`HttpBankGatewayAdapter` / `BankCardVerifyPort` / `CompositeNavSource`）与 `MockGatewayAdapter` 已就绪，上线前需按具体合作银行/三方支付/四要素核验商注入真实商户号、证书私钥与渠道报文适配，并完善已登记资金跨日退票后的自动关联冲正凭证流。

## P2（可观测性与工程化）

- [x] **P2-1：Actuator / Prometheus 指标与健康探针**
  - 暴露 `/actuator/health`（含 `samBusiness` 探针）及业务 Prometheus 指标。
- [x] **P2-2：全链路 MDC TraceId、Service/Manager 最小原子事务重构与 CI 全链路自动化门禁**
  - 所有 9 个业务模块落地 `service.manager.*Manager` 最小原子事务边界；全部 SQL 脚本归并整理至 `db/init/`；`scripts/verify-all.mjs` 与 `.github/workflows/ci.yml` 打通空库初始化 + P0/P1/并发/压测 + 备份恢复全自动验证门禁。
- [ ] **P2-3：监管合规报送与多法人账套隔离（演进项）**
  - 反洗钱大额/可疑交易报送报文导出、多机构独立财务账套隔离及更细粒度的资金账户异常监控。
