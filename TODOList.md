# SAM 项目未完成与待完善功能清单（TODOList）

> 基于当前代码库与本地联调现状梳理。此前规划的核心里程碑 `P0-1 ~ P0-4`、`P1-1 ~ P1-6`、`P2-1 ~ P2-3`（含三级业务域菜单重构、高危权限拆分、测试万能验证码开关与多源降级交易日历）均已落地并通过回归验证（历史已完成明细见 [TODO.md](TODO.md)）。
>
> 本文档聚焦**生产真实环境上线前仍缺失的外部联调、业务闭环深化与工程化增强项**。

---

## P0（生产上线阻断项 — 真实外部联调与安全门禁）

- [ ] **1. 银行与三方支付通道真实生产联调**
  - **现状**：已具备 `CmbDirectGatewayAdapter`（`CMB_H2H`）、`IcbcH2hGatewayAdapter`（`ICBC_H2H`）、`AlipayEnterpriseGatewayAdapter`（`ALIPAY_ENT`）、`UnionPayVerify4GatewayAdapter`（`UNIONPAY_VERIFY4`）及 mTLS `GatewayHttpSupport` 代码与模拟联调脚本，但尚未接入银行真实专线/沙箱环境。
  - **待办**：
    - 注入真实商户号、公私钥、PKCS12/JKS 证书与银行回调白名单，通过 `POST /settlement/gateway/probe` 完成真实证书体检；
    - 实测银行真实幂等键重试（`idempotent-submit`）、异步回执验签、T+1 对账单拉取与跨日退票真实回流；
    - 生产环境强制核验 `sam.gateway.allow-mock=false`、`sam.approval.strict-direct-block=true`。

- [ ] **2. 中登 / 外接 TA 真实 SFTP 密钥与生产回盘联调**
  - **现状**：`OfdSftpGateway` 已实现 `SFTP`（Apache MINA SSHD）与 `LOCAL_DIR` 双模式及 `OFD` 全套定长 GBK 报盘（`A1`/`A2`/`01`/`02`/`03`/`04`/`05`/`06`/`OFDINDEX`），自动化测试主要在 `LOCAL_DIR` 模式下验证。
  - **待办**：
    - 配置真实 TA 前置机 SFTP 主机、SSH 私钥、目录权限与定时收发窗口；
    - 与外部 TA 联调真实 `01 -> 02`、`A1 -> A2`、`03` 分红与 `04` 持仓核对，验证字段截断、GBK 特殊字符（生僻字姓名）及异常回盘重跑。

- [ ] **3. 生产部署安全与数据清理基线**
  - **现状**：`01_init_dml.sql` 包含演示账号（`admin`/`sam_ops`/`trade01`/`settle01`/`ta01`）与 `9xxxxx` 虚构产品种子数据。
  - **待办**：
    - 生产库禁止直接导入演示主数据，单独准备真实机构、账套、角色与初始管理员账号，并强制开启 MFA（TOTP）；
    - 核验 `prod` Profile 下 `sam.security.login.captcha-test-bypass=false`、`sam.nav.fallback-to-mock=false`、`springdoc.swagger-ui.enabled=false` 及所有密钥均走环境变量/KMS 注入。

---

## P1（运营闭环深化 — 监管直报、估值核对与基础体验）

- [ ] **4. 反洗钱监管报送前置机直连与回执自动回采**
  - **现状**：`AmlReportServiceImpl` 与 `AmlXmlBuilder` 已支持大额/可疑交易筛查、生成 PBOC-JR-0053 标准 XML 导出包及人工登记人行回执（`SUBMITTED`）。
  - **待办**：
    - 对接人行反洗钱中心或内部合规报送前置机传输通道，实现 XML 报送包自动上传、受理状态轮询与人行回执号自动回填闭环。

- [ ] **5. 托管行估值表解析与净值自动复核引擎**
  - **现状**：`NavSource` 已支持多渠道公募净值拉取与外部估值文件配置位（`valuation-file`），但缺少标准托管行估值表（资产估值表 Excel/DBF/XML）的明细解析与自动复核逻辑。
  - **待办**：
    - 实现主流托管行估值表解析器，提取基金资产净值、单位净值、累计净值、应付管理费/托管费/销售服务费；
    - 与系统内 `product_fee_accrual` 日计提金额及手工录入净值自动交叉核对，超阈值自动触发告警与净值更正待复核单。

- [ ] **6. 合规/财务预置演示账号与多机构一键初始化向导**
  - **现状**：`01_init_dml.sql` 已新增 `compliance_ops`（id=5）与 `finance_ops`（id=6）角色并绑定完整权限，但 `sys_user` 尚未预置对应演示账号；新增机构与独立账套需分别在用户、角色、账套页面配置。
  - **待办**：
    - 视演示需要补充 `compliance01` / `finance01` 演示账号与预设菜单验证；
    - 提供「新机构/新账套初始化向导」，一键创建 `fin_ledger_book`、机构管理员角色与基础号段校准。

- [ ] **7. 交易日历官方数据源二次覆盖机制**
  - **现状**：`TradeCalendarServiceImpl` 已支持 `ashareapi → szse → holiday-cn → timor` 四级降级（当前 2027 年已由 `holiday-cn` 推算入库 243 个开市日）。
  - **待办**：
    - 当每年底交易所正式发布次年休市安排、`ashareapi` 或深交所官方月历开始返回数据时，支持定时任务自动识别当前年份 `source` 为推算源（`holiday-cn`/`timor`）并自动用官方数据源覆盖校准（保留 `manual` 人工调整记录）。

---

## P2（工程化、可观测性与业务扩展）

- [ ] **8. 前端自动化测试体系建设**
  - **现状**：后端拥有 61 项 JUnit 单测及 `scripts/*.mjs` 全链路集成/并发/压测脚本；前端 `web/` 目前仅有 `vue-tsc --noEmit` 静态类型检查与构建校验，缺少组件单测与浏览器自动化回归用例。
  - **待办**：
    - 引入 Vitest 覆盖 `money.ts`、权限指令/菜单树裁剪、表单校验等核心逻辑；
    - 引入 Playwright 固化关键页面（登录、三级菜单切换、下单/清算/TA/监控/角色授权）冒烟回归脚本。

- [ ] **9. 可观测性与金融日志脱敏强化**
  - **现状**：已具备 `MDC traceId`、`OperLog` 审计、`/actuator/health` 与 Prometheus 业务指标。
  - **待办**：
    - 接入 OpenTelemetry / SkyWalking 分布式链路导出与统一日志归档；
    - 为控制台/文件日志增加证件号、银行卡号、手机号、Token 等敏感字段全局脱敏过滤器。

- [ ] **10. 场内证券交易业务扩展（按需规划）**
  - **现状**：当前全面聚焦场外开放式基金与货币基金运营。
  - **待办**：若后续业务扩展至场内 ETF/LOF/股票交易，需新增证券主数据、实时行情订阅、券商报单与撤单、部分成交回报处理、日内风控及组合头寸核算模块。

---

## 场内证券交易业务扩展待办清单（按阶段推进）

> 若将系统从场外基金运营扩展至场内证券交易（A 股、ETF/LOF、债券、可转债等），按以下六个模块分阶段落地：

### 一、证券主数据与市场规则（基础域）
- [x] **证券主数据建模**：按交易所（`SSE` / `SZSE` / `BSE`）维护证券代码、证券类别（股票/ETF/LOF/债券/可转债）、板块、交易状态（正常/停牌/退市）、T+0/T+1 交收制度、涨跌幅限制、价格笼子比例、最小报价单位（Tick）、买卖最小申报单位（手/股/张）与单笔上限（已落地 `sam-exchange` 模块、`exchange_security` 表与 `/exchange?tab=security`）。
- [x] **股东账户与交易单元管理**：客户/产品下扩展沪深股东代码、交易单元/席位号（PBU）与指定交易/托管生效状态绑定（已落地 `exchange_shareholder_account` 表与 `/exchange?tab=shareholder`）。
- [x] **交易所盘中时段与集合竞价规则**：在 `TradeCalendarService` 基础上扩展开盘集合竞价、连续竞价、午间休市、收盘集合竞价、不可撤单窗口（09:20-09:25、14:57-15:00）及盘中可报单/可撤单实时状态判定，并提供申报价格/数量合规试算（已落地 `exchange_market_session` 表、`/exchange/session/status`、`/exchange/security/validate-order` 与 `/exchange?tab=session`）。

### 二、实时行情与盘前风控（风控与行情域）
- [x] **实时行情接入适配层**：抽象 `MarketQuoteAdapter`（含 `MockMarketQuoteAdapter`），接入 Level-1/Level-2 五档快照行情（`exchange_quote_snapshot` 表、`ExchangeQuoteService`），支撑市价/限价价格笼子校验、实时盯市估值（`marketValueYuan` / `unrealizedPnlYuan`）与 `/exchange?tab=quote` 五档盘口展示。
- [x] **盘前验资验券与实时冻结**：委托受理前实时校验可用资金与可卖证券（含 T+1 `today_bought_qty` 限制），通过 `ExchangeManager` 在最小原子事务内完成买入冻结资金（`CustomerFundAccountService.freezeForPurchase`）或卖出冻结可卖持仓（`exchange_position.available_qty → frozen_sell_qty`），撤单时条件守卫原子解冻。
- [x] **场内合规与交易风控规则**：实现涨跌停/价格笼子（`priceCagePct`）校验、单笔最大申报股数、T+1 限制、同客户反向挂单自成交防范（对敲拦截）及合规黑名单拦截（`RiskControlService`），持久化 `risk_evidence_json` 与风险证据流水，并在 `/exchange?tab=order` 提供盘前预检、下单与撤单面板。

### 三、委托报盘与成交回报（交易执行域）
- [x] **券商/交易所报盘通道适配**：抽象 `BrokerOrderGateway`（含 `MockBrokerOrderGateway`），支持委托申报、撤单、模拟断线、断线重连与未结委托补拉同步（`syncOpenOrders`）。
- [x] **场内委托状态机重构**：支持 `PENDING_NEW → NEW → PART_FILLED → FILLED / PART_CANCELED / CANCELED / REJECTED` 全生命周期流转与 `exchange_order` 通道/均价字段追踪。
- [x] **成交回报幂等与乱序处理**：新建 `exchange_execution` 表与 `uk_ex_broker_exec (broker_order_id, exec_id)` 唯一约束防重，行锁内逐笔更新成交量/成交均价、兼容先撤单后迟到成交乱序（`CANCELED → PART_CANCELED`），并按比例实扣冻结资金/持仓及全成释放多余冻结资金，配套 `/exchange?tab=execution` 控制台。

### 四、场内持仓、成本核算与交收清算（清算与 TA 域）
- [x] **场内持仓与 T+1 冻结分离**：区分总持仓、可卖持仓、当日买入冻结（`today_bought_qty` T+1 可卖）、在途卖出冻结（`frozen_sell_qty`），行锁防并发丢失，并支持日终 T+1 持仓批量释放（`releaseTPlusOnePositionsAtomically`）。
- [x] **税费计算引擎**：实现 [ExchangeFeeCalculator.java](file:///d:/Coding/DeepAuto/sam-asset-invest/sam-exchange/src/main/java/com/sam/invest/exchange/fee/ExchangeFeeCalculator.java)，覆盖双向佣金（含最低 5 元门槛）、印花税（卖出单边）、过户费、经手费与证管费分口径计算，成交回报落库税费明细与净清算金额。
- [x] **多口径成本与盈亏核算**：新建 `exchange_position_lot` 批次表，支持移动加权平均（`WEIGHTED_AVG`）与先进先出（`FIFO`）双口径成本法切换及卖出已实现盈亏、浮动盈亏实时核算。
- [x] **日终中登与券商结算对账**：新建 `exchange_clearing_recon` 表与 [ExchangeClearingServiceImpl.java](file:///d:/Coding/DeepAuto/sam-asset-invest/sam-exchange/src/main/java/com/sam/invest/exchange/service/ExchangeClearingServiceImpl.java)，完成 `T+1` 担保交收轧差核对与日终零差异校验，配套 `/exchange?tab=clearing` 清算台。

### 五、场内特色业务与公司行动（扩展域）
- [x] **公司行动（Corporate Action）**：新建 `exchange_corporate_action` 表与 `executeCorporateActionAtomically`，支持除权除息（XD/XR）理论参考价重算、派息、送股/转增、配股缴款与红利差异化个税（`LT_1M` 20% / `1M_1Y` 10% / `GT_1Y` 0%）计算。
- [x] **ETF 一级市场申赎（按需）**：新建 `exchange_etf_pcf` 表与 [ExchangeSpecialBizServiceImpl.java](file:///d:/Coding/DeepAuto/sam-asset-invest/sam-exchange/src/main/java/com/sam/invest/exchange/service/ExchangeSpecialBizServiceImpl.java)，支持每日 PCF 清单发布、实物申购/赎回及现金替代多退少补核算。
- [x] **可转债业务（按需）**：新建 `exchange_special_order` 表，支持转股申报（含零碎尾差现金退回）、回售申报、强赎提醒与到期兑付，配套 `/exchange?tab=corporate` 业务台。

### 六、账套核算、监控与工程化（平台域）
- [ ] **多法人账套与复式凭证扩展**：按 `book_code` 隔离证券与资金头寸，补充证券买卖、交收、税费与公允价值变动凭证模板。
- [ ] **盘中异常监控与交易终端前端**：新增报盘滞留、废单突增、行情断流预警及五档盘口/快捷撤单交易面板。
- [ ] **模块边界与回归门禁**：独立 `sam-exchange` 模块并配套并发撮合回报、部分成交撤单与日终交割对账自动化测试脚本。
