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
- [x] **P1-2：中登 / 外接 TA 完整标准协议与产品全生命周期完善**
  - *已完成*：
    1. 产品募集成立最低门槛校验（`min_establish_amount` / `min_establish_holders`）、日终到期自动判断（`EodBatchJob` 17:45 `RAISE_SETTLE`）、**募集失败自动撤单解冻与已缴款本息全额退款**（`status=5` 终态留痕与 `RAISE_FAIL_REFUND` 资金台账零差异）；
    2. **二阶段产品清盘流程**：一阶段冻结为清算中（`status=2`）并自动清理未缴款/待确认单 -> 在途阻塞校验与试算预览 -> 经 `PRODUCT_LIQUIDATE` 双人复核批准后按持仓户清零份额、写入 `biz_type=9` 确认与台账并生成清盘返款单（`source_type=3`、`LIQUIDATE_INFLOW`），完成后归档为 `status=6（已清盘）`；
    3. **中登 OFD 标准定长 ASCII/GBK 编解码与 `OFDINDEX` 索引校验**（`OfdFixedCodec`）：完整覆盖账户类报文（`A1`/`A2` 开/销/改户与 `ta_account_no` 同步）、交易类报文（`01`/`02`/`03`/`04`）、参数类报文（`05` 净值下发与 `06` 分红参数下发），并支持 **SFTP / 前置机共享目录**定时自动收发（`OfdSftpJob`）及巨额赎回（`DEFER`/`PRORATA`/`CANCEL`）。
- [x] **P1-3：产品费用财务划付闭环与销售服务费/货基结转/红利税细节**
  - *已完成*：
    1. 新增**份额类别（A/B/C）与 C 类销售服务费率（`fee_sales_service`）**按日计提；历史日费用补跑优先读取 `holding_daily_snapshot` 时点份额；支持按月/季汇总 `product_fee_accrual` 生成应付费用划款清算单（`source_type=4`，`ACCRUED -> PAYING`）及产品专户出账完成自动核销（`-> SETTLED`）；
    2. 货币基金支持**未付收益日计提（`UNPAID_ACCRUE`）+ `EodBatchJob`（18:05 `MONEY_FUND_YIELD`）月末自动结转（`MONTHLY_CARRY`）+ 全额赎回自动结转当期未付收益（`REDEEM_CARRY`）**；
    3. 权益分红支持**个人/机构红利所得税代扣代缴**（税前/税款/税后明细留痕）与**除息日（XD）产品净值扣减校核**（`xd_check_status` / `/dividend/plan/xd-check`）。
- [x] **P1-4：可运营的风控规则版本、黑名单与交易证据留存**
  - 新增 `risk_rule_version`、`risk_blacklist` 与不可篡改 `trade_risk_evidence`（含 SHA-256 完整性校验），申购/转换/定投全入口联合生效。
- [x] **P1-5：告警通知与对账单/凭证导出中心**
  - 新增 `alert_rule` / `alert_record`（冷却去重、SSE 实时推送与 HMAC 签名 Webhook）与统一导出中心 `/export/**`（`export_record` SHA-256 审计台账）。
- [x] **P1-6：生产真实银行/三方认证通道接入替换与跨日退票全自动冲正**
  - *已完成*：
    1. 新增**银行/三方私有协议适配器与 mTLS 证书体系**：`CmbDirectGatewayAdapter`（`CMB_H2H` XML `DCPAYMNT`/`NTQRYEBP`/`GetTransInfoEX`）、`IcbcH2hGatewayAdapter`（`ICBC_H2H` XML `PAYENT`/`QPAYENT`/`QHISD`）、`AlipayEnterpriseGatewayAdapter`（`ALIPAY_ENT` OpenAPI Form + RSA2 字典序签名与回调验签）、`UnionPayVerify4GatewayAdapter`（`UNIONPAY_VERIFY4` AES-256-GCM 敏感字段加密四要素鉴权）及 `GatewayHttpSupport`（PKCS12/JKS `KeyStore`+`TrustStore` mTLS 构建、证书加载/过期巡检、`POST /settlement/gateway/probe` 通道体检）；上线仅需通过环境变量注入真实商户号、公私钥与证书路径即可无改码切换；
    2. 完善**已出账/已终态跨日退票全自动冲正闭环**：新增 `settlement_bounce_reversal` 冲正凭证台账，支持网关滞后 `BOUNCED` 回调（含原 `SUCCESS` 流水跨日退票与客户提现退回 `WITHDRAW_BOUNCE_REFUND`）、对账单退票回流自动识别（`direction=0` 退票/退汇匹配 `FK`/`GW`）与手工冲正 `/settlement/bill/bounce-reverse`；自动生成银行冲正回流流水（`TP-...`、`direction=0`）、回冲客户资金台账（`PAYOUT_BOUNCE_REVERSAL`，余额不足时挂起 `BOUNCE_HOLD`/`CLAWBACK_PENDING` 支持 `/settlement/bounce/retry-clawback` 追回）、联动回退赎回订单（`COMPLETED -> CONFIRMED`、`PAYOUT_BOUNCE`）与产品费用核销状态（`SETTLED -> PAYING`），日终资金台账核对净额零差异。

## P2（可观测性与工程化）

- [x] **P2-1：Actuator / Prometheus 指标与健康探针**
  - 暴露 `/actuator/health`（含 `samBusiness` 探针）及业务 Prometheus 指标。
- [x] **P2-2：全链路 MDC TraceId、Service/Manager 最小原子事务重构与 CI 全链路自动化门禁**
  - 所有 9 个业务模块落地 `service.manager.*Manager` 最小原子事务边界；全部 SQL 脚本归并整理至 `db/init/`；`scripts/verify-all.mjs` 与 `.github/workflows/ci.yml` 打通空库初始化 + P0/P1/并发/压测 + 备份恢复全自动验证门禁。
- [x] **P2-3：监管合规报送与多法人账套隔离（演进项）**
  - *已完成*：
    1. **多法人独立财务账套隔离**：新增 `fin_ledger_book`（独立法人编码、统一社会信用代码、人行报送机构码、独立自然人/机构 AML 阈值）与 `fin_voucher_entry` 复式凭证分录表；`sys_role` 新增 `scope_book_codes` 并通过 `DataScopeService.checkBook` / `resolveBookForWrite` 在客户资金户、资金流水、基金产品、费用计提、清算单、银行流水及财务凭证间建立全链路 `book_code` 账套隔离；`SettlementManager` 与 `TaServiceImpl` 自动过账申购到账、返款/费用划付、跨日退票冲正与日计提凭证，`BankFlowManager.autoMatch` 强制禁止跨账套现金勾兑，`FinVoucherController` 提供分账套复式分录查询与科目试算平衡（`SUM(debit) == SUM(credit)`）；
    2. **更细粒度的资金账户异常监控**：新增 `fund_account_anomaly` 台账与 `FundAnomalyServiceImpl` 扫描引擎，覆盖短时快进快出（`FAST_IN_OUT`）、中额多笔拆单规避大额标准（`STRUCTURED_SPLIT`）、长期睡眠户突发大额启用（`DORMANT_REACTIVATED`）、高频银行卡四要素认证失败（`FREQ_VERIFY_FAIL`）与异常透支/超额冻结（`OVERFREEZE_OR_SPIKE`），联动 4 条 `FUND_ANOMALY` 告警规则自动写站内通知 + SSE 推送，支持异常核查处置与一键升级转 AML 可疑报告；
    3. **反洗钱大额/可疑交易监管报送与标准 XML 导出**：新增 `aml_report_record` 台账、`AmlReportServiceImpl` 与 `AmlXmlBuilder`，支持按账套分别对自然人 `0503` 与机构 `0502` 大额交易（LVTR）及黑名单/异常账户可疑交易（STR）自动筛查，生成符合 PBOC-JR-0053 规范的 UTF-8 XML 报送包（`/aml/**`、`/export/aml-xml`、`/export/aml-ledger`、`/export/fin-vouchers`），强制写入 `export_record` SHA-256 不可篡改审计摘要并支持人行回执核销（`SUBMITTED`）。
