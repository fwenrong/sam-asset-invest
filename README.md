# SAM · Smart Asset Manage（汇盈通 · 实时投资交易管理系统）

![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)
![JDK](https://img.shields.io/badge/JDK-25-orange.svg)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.2-green.svg)
![MySQL](https://img.shields.io/badge/MySQL-8.4-blue.svg)

面向金融机构基金运营的投资交易管理系统，覆盖委托受理、资金清算和 TA 份额登记。委托提交后可立即查询受理结果，资金状态按银行结果推进，份额按产品交易日、有效净值和 TA 确认规则登记。

技术栈：**JDK 25（LTS）· Spring Boot 4.1.2 · MyBatis-Plus 3.5.18.1（boot4 starter）· MySQL 8.4 · Vue 3 + TypeScript + Element Plus · Maven 多模块**。

<p align="center">
  <img src="main.png" alt="SAM 汇盈通工作台预览" width="92%" />
  <br />
  <sub>SAM · 汇盈通机构运营台界面预览</sub>
</p>

## 功能全景

| 域 | 能力 |
|---|---|
| 工作台 | 管理/申购/赎回 KPI、净值走势、近 7 日申赎对比、产品规模分布、待办、实时动态（30s 轮询） |
| 客户管理 | 个人/机构客户 CRUD、资金账户、冻结（联动冻结资金账户）、详情抽屉联动持仓与近期交易 |
| 产品管理 | 产品 CRUD、费率维护、净值录入 / 数据源同步、暂停申购、详情抽屉（净值走势图 + 分红历史） |
| 交易管理 | 申购、赎回、基金转换、定投，含幂等下单、撤单、交易日历与截点、适当性检查和产品交易限额。订单可查看状态时间线、筛选和保存视图 |
| 资金清算 | 缴款、返款、代扣、银行网关回调与查单、通道流水、银行流水匹配、对账单导入和人工差异处理 |
| 份额登记（TA） | 单笔和批量确认登记、份额台账、OFD 申请与确认文件交换、巨额赎回处理、冲正、日终核对 |
| 持仓查询 | 客户×产品持仓、市值/浮盈实时计算（红涨绿跌 + 符号/百分比双重表达） |
| 分红管理 | 方案状态链（预案→公告→生成明细→发放）、现金分红（联动返款单）、红利再投（联动 TA 确认与台账） |
| 系统管理 | 用户、角色、菜单和按钮级权限，交易岗、清算岗与 TA 岗分离，支持 MFA 和操作审计 |

## 生产上线待完善

首个上线范围按场外基金运营规划。建议先选定一家银行或托管机构、一个 TA 和一类基金，跑通申购与赎回两条链路。P0 项用于判断能否接入真实资金，P1 项用于扩大运营规模。

| 优先级 | 领域 | 待完善及验收目标 |
|---|---|---|
| P0 | 资金指令与恢复 | HTTP 资金指令随本地清算单或账户冻结一起提交，后台持原网关流水号发送和查证。真实上线前需联调银行幂等、查证与回调约定，并通过 `sam.gateway.allow-mock=false` 关闭模拟通道。仅在通道明确支持同键重发且查证返回 `NOT_FOUND` 时启用通道配置 `idempotent-submit`。 |
| P0 | 正式净值与份额确认 | 普通申赎、基金转换及巨额赎回比例确认使用申请日的正式净值，确认记录保留净值引用。正式来源为有权限的人工发布和估值文件。没有来源的历史净值需核验后重新发布。OFD 回盘须核对净值、份额、金额和费用，真实 TA 报文及正式净值更正流程仍待联调与完善。 |
| P0 | 对账、日终和账务完整性 | 银行对账单支持按流水身份防重，日终检查银行凭证覆盖、清算单和网关流水与客户资金台账的一致性。按业务日重跑可查看当日和前期未平账差异、在途清算单与查证失败。仍需联调托管总账、跨日退款和退票。历史份额余额核对需要持仓快照。 |
| P0 | 关键操作复核 | 在现有岗位权限和操作日志基础上，为真实出款、人工到账或核销、净值更正、份额冲正及收付账户变更加经办与复核。按机构或业务范围约束操作对象，留存审批决定、原因和前后值。 |
| P0 | 可部署与可恢复 | 建立全新库初始化及存量升级的 CI 验证，演练银行和 TA 不可用、Redis 或进程重启、MySQL 备份恢复。关键指标至少覆盖在途单龄、未平账金额、净值缺失和日终失败，并定义可用性、恢复时间和可接受数据丢失范围。 |
| P1 | 盘中运营 | 当前工作台每 30 秒轮询近期动态。为委托、资金在途、待确认与异常积压定义更新时效，提供增量订阅或按需刷新、断线补拉和异常待办，并按渠道、产品和业务日期查看。 |
| P1 | 可运营的风控 | 在现有适当性、余额与产品限额基础上，完善规则版本和交易证据、预警与例外审批。根据首个机构和产品的规则确认客户身份校验、黑名单、集中度及留存口径。 |

现状可从 [清算服务](sam-settlement/src/main/java/com/sam/invest/settlement/service/SettlementServiceImpl.java)、[网关服务](sam-settlement/src/main/java/com/sam/invest/settlement/service/gateway/BankGatewayServiceImpl.java)、[产品净值服务](sam-product/src/main/java/com/sam/invest/product/service/ProductServiceImpl.java)、[TA 文件交换](sam-ta/src/main/java/com/sam/invest/ta/service/OfdExchangeServiceImpl.java)及[日终服务](sam-ta/src/main/java/com/sam/invest/ta/service/EodBatchServiceImpl.java)核对。开发和验收场景见 [AGENTS.md](AGENTS.md#交易链路验收场景)。

若业务范围包含交易所证券，再定义证券主数据与行情、券商报单与撤单、部分成交回报、盘中风险和组合头寸管理。

## 技术栈与关键组件

- **后端**：Spring Boot 4.1.2（Jackson 3 / Flyway 独立模块）、MyBatis-Plus `mybatis-plus-spring-boot4-starter`、Sa-Token 1.46（boot4 starter 与 `sa-token-redis-template`）、Flyway 12、springdoc-openapi
- **前端**：Vue 3.5 + TS + Vite + Pinia + Element Plus + ECharts，视觉 Token 见 `web/src/styles/tokens.css`
- **数据存储**：MySQL 8.4（`utf8mb4`）保存业务数据，Flyway 管理增量迁移，Redis 为交易和日终等流程提供分布式锁

## 架构

模块化单体，Maven 多模块单向依赖链（禁止循环）：

```
sam-invest (聚合根)
├── sam-dependencies   版本 BOM（唯一版本声明点）
├── sam-common         统一返回/异常/分页/审计基类/号段服务 SerialService
├── sam-system         用户/角色/菜单/Sa-Token 鉴权数据源
├── sam-customer       客户、资金账户
├── sam-product        产品、净值、净值数据源适配层（NavSource）
├── sam-trade          订单状态机、费用计算器（外扣法）、幂等下单
├── sam-settlement     缴款/返款单状态机、银行通道抽象（BankChannel）
├── sam-holding        持仓（行锁原子变更）
├── sam-ta             份额确认/登记、台账分录、批量确认、日终核对
├── sam-dividend       分红方案/明细、现金/再投双链路
├── sam-dashboard      工作台聚合
└── sam-server         启动模块（装配 + Flyway + 配置）

web/                   Vue3 前端（/api 代理到后端 48080）
```

依赖方向：`common → system → customer → product → trade → settlement → holding → ta → dividend → dashboard → server`。

## 核心设计约定（修改代码前必读）

1. **金额纪律**：金额一律 `BIGINT` 存"分"、Java 侧一律 `Long`（禁 double/float/BigDecimal 表示金额）；份额/净值/每份额分红等"单位值"保持 `DECIMAL(26,8)` + `BigDecimal`。金额与单位值混算以元（scale 2、HALF_UP）为中间量，结果经 `MoneyUtil.toFen()` 取分为止；传输层 `Long` 统一序列化为 String（前端 JS 精度安全），前端分↔元转换唯一入口 `web/src/utils/money.ts`，展示一律元。
2. **状态机**：订单（SUBMIT→PAID→CONFIRMED→REGISTERED / COMPLETED，任意非终态可 CANCELLED）与清算单据（PENDING→ARRIVED / TRANSFERRED→COMPLETED）每次转移必须走「条件更新守卫」（`UPDATE ... WHERE status = 期望原态`，影响行数 0 即并发冲突）并追加 `*_log` 日志。分红方案状态链同理（`claimStatus`）。
3. **持仓原子性**：一切持仓变更必须先 `lockOrCreateHolding`（`SELECT ... FOR UPDATE`）行锁，锁序恒为 **持仓行 → 订单行**；台账分录的 `after_shares` 必须在行锁内计算。
4. **批量处理不包整体事务**：`batchConfirm` 逐单独立事务 + 每单 try/catch（整体事务下内层异常会标记 rollback-only，捕获后提交仍抛 `UnexpectedRollbackException`），并保留 CONFIRMED 未登记的恢复扫描。
5. **单号**：一律走 `SerialService`（`biz_serial` 号段表，事务内行锁步进），禁止 count+1。**号段行初始化/漂移后必须与存量最大号对齐**（参见 [01_init_dml.sql](sam-server/src/main/resources/db/init/dml/01_init_dml.sql)）——号段值落后于业务表会重放撞号。
6. **幂等**：下单携带 `client_req_id`（唯一约束兜底，重复提交返回既有订单）；缴款/返款单、分红明细以唯一键防重。
7. **禁止整实体回写**：并发下会把读取时的旧状态覆盖回去；更新必须定向列（LambdaUpdateWrapper set）。
8. **聚合优先**：跨行统计（日终核对、清算 KPI）用 SQL `GROUP BY`，禁止全表加载进内存。
9. **审计与删除**：逻辑删除 `deleted` + 审计四字段由 MyBatis-Plus 自动填充（无会话上下文记为 `system`）。
10. **适配层**：银行网关由 `BankGatewayAdapter` 适配 HTTP、离线对账和模拟通道，净值源由 `NavSource` 适配多数据源与估值文件，交易费率由 `FeeCalculator` 计算。

## 快速开始

本地运行需要 JDK 25、Maven 3.9+、MySQL 8.4、Redis 和 Node 20.19+。

先在 MySQL 创建 `sam_invest`，在该库依次执行 [建表脚本](sam-server/src/main/resources/db/init/ddl/01_init_ddl.sql)和[初始化数据脚本](sam-server/src/main/resources/db/init/dml/01_init_dml.sql)（全量表结构与初始数据已全部整理合入 `db/init/ddl/` 与 `db/init/dml/`）。初始化数据包含演示账号与虚构主数据。后端启动时，Flyway 对已初始化的库建立基线，后续新发布版本增量脚本可放于 `db/migration/`。连接参数见 [application.yaml](sam-server/src/main/resources/application.yaml)。

```bash
# 后端
mvn -s mvn-settings.xml -DskipTests clean install
java -jar sam-server/target/sam-server.jar          # 端口 48080
#    接口文档：http://127.0.0.1:48080/swagger-ui/index.html

# 前端
cd web && npm install
npm run dev -- --port 5175                          # http://localhost:5175（/api 代理到 48080）
```

Docker Compose 已内置 MySQL 8.4（启动自动挂载 `db/init/` 初始化）、Redis 7 与后端服务，可直接一键拉起：

```bash
docker compose up -d
# 后端: http://127.0.0.1:48080/swagger-ui/index.html
# 前端: cd web && npm install && npm run dev -- --port 5175
```

> 若默认 Maven 仓库不可达，使用项目根目录 `mvn-settings.xml`（公共镜像）构建。

## 演示账号

| 账号 | 密码 | 角色 | 可见范围 |
|---|---|---|---|
| admin | admin123 | 超级管理员 | 全部 |
| trade01 | sam@2026 | 交易岗 | 工作台/客户/产品/交易/持仓，交易全操作 |
| settle01 | sam@2026 | 清算岗 | 交易岗范围 + 资金清算 |
| ta01 | sam@2026 | TA 登记岗 | 交易岗范围 + 份额登记 |

种子数据均为虚构演示数据（「汇盈通」演示集），产品代码使用 9xxxxx 虚构段。

## 验证脚本

```bash
node scripts/verify-all.mjs          # 一键自动化编排：静态审计 + 空库 db/init 初始化 + 启动服务端 + 全量 P0/P1/并发/压测（CI 同源）
node scripts/concurrency-test.mjs    # 11 项并发断言：单号唯一/幂等/超额赎回竞态/分红双发/批量失败隔离/日终核对
node scripts/load-test.mjs           # 50 并发下单 + 150 单确认登记吞吐
node scripts/p0-settlement-test.mjs  # HTTP 受理后断开、正式净值与 OFD 回盘、对账防重和日终差异
node scripts/p03-p04-test.mjs        # TraceId/Prometheus/风控证据快照、RSA2网关防重放、外接TA 01->02/03/04及持仓快照
node scripts/p1-monitor-risk-export-test.mjs # SSE 断线游标补拉、盘中异常与签名告警、风控规则版本/黑名单及导出审计中心
node scripts/p2-lifecycle-test.mjs   # 募集门槛与到期失败自动本息退款、二阶段产品清盘冻结/双人复核/份额归零与返款闭环
powershell -ExecutionPolicy Bypass -File scripts/backup-restore-drill.ps1 # MySQL + Redis 备份与隔离恢复核对（Linux 用 .sh）
```

脚本会写入业务数据，请在隔离演示库运行。并发与负载脚本需要先发布测试产品申请日的正式净值，并在交易日截点前执行。P0 脚本使用尚未发布测试产品当日净值的新演示库，并启动本地模拟银行服务。

## 参与贡献

欢迎 Issue 与 Pull Request，贡献流程与代码约定见 [CONTRIBUTING.md](CONTRIBUTING.md)；面向 AI 编码代理的工程指南见 [AGENTS.md](AGENTS.md)。

## 许可证

[Apache-2.0](LICENSE) © SAM Contributors。允许商用、修改、分发，附带专利授权条款。
