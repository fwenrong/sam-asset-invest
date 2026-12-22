# SAM · Smart Asset Manage（汇盈通 · 实时投资交易管理系统）

![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)
![JDK](https://img.shields.io/badge/JDK-25-orange.svg)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.2-green.svg)
![MySQL](https://img.shields.io/badge/MySQL-8.4-blue.svg)
![Vue](https://img.shields.io/badge/Vue-3.5-42b883.svg)

面向金融机构场外基金运营的实时投资交易管理系统，覆盖委托受理、多通道资金清算、TA 份额登记、多法人财务账套、盘中风控监控与监管合规报送。委托提交后实时反馈受理结果，资金状态随网关/银行流水异步推进，份额按产品交易日历、正式净值与 TA 确认规则登记。

<p align="center">
  <img src="main.png" alt="SAM 汇盈通工作台预览" width="92%" />
  <br />
  <sub>SAM · 汇盈通机构运营台界面预览</sub>
</p>

## 功能全景（三级业务域导航）

| 一级业务域 | 二级子模块 | 核心能力 |
|---|---|---|
| **工作台** | 运营总览 | 管理规模/申购/赎回 KPI、净值走势、近 7 日申赎对比、产品分布、待办事项与实时动态 |
| **客户与产品** | 客户中心 / 产品中心 | 个人与机构客户档案、资金账户及四要素实名认证、冻结联动；产品费率/A-B-C 份额、募集门槛与失败退款、二阶段清盘、多渠道净值同步与净值更正 |
| **交易运营** | 委托交易 / 持仓与收益 | 申购、赎回、基金转换、定投计划（幂等下单、撤单、15:00 截点顺延、适当性/风控证据快照）；实时持仓与每日持仓快照、分红管理（个人/机构红利税代扣、XD 除息校核、现金/再投双链路） |
| **清算与登记** | 资金清算 / TA 份额登记 | 缴款/返款/代扣单、银行流水与跨账套隔离自动匹配、三方对账单、多银行网关通道（招行/工行银企直连、支付宝企业网关、银联四要素、模拟/离线）、跨日退票全自动冲正与追回；TA 确认与红冲调账、份额台账、巨额赎回处置、货基未付收益与月末/全赎结转、销售服务费计提与划款、日终批处理、`OFD` 全套定长 GBK 报文与 SFTP 自动收发 |
| **财务与报表** | 账务核算 / 报表导出 | 多法人独立财务账套（`fin_ledger_book`）、复式凭证自动过账与科目试算平衡；对账单、金融凭证与合规明细统一导出（SHA-256 审计留痕） |
| **风控合规与监控** | 实时监控 / 风控复核 / 监管报送 | 盘中异常明细、资金账户异常扫描（快进快出/拆单/睡眠户激活等）、告警通知台、告警规则与签名 Webhook、SSE 实时事件流与断线游标补拉；双人复核中心（Maker-Checker）、风控规则版本与多维度黑名单；反洗钱大额/可疑交易（LVTR/STR）筛查与 PBOC-JR-0053 XML 报送 |
| **系统管理** | 组织权限 / 基础参数 / 审计日志 | 用户、角色（6 预置角色 + `org_code`/`data_scope`/产品线/账套四维隔离）、三级菜单与按钮权限；数据字典、多源降级交易日历（`ashareapi` → 深交所 → 国务院节假日推算）；操作审计日志、MFA（TOTP）与密码安全策略 |

> 尚未完成或待生产环境联调的事项见 [TODOList.md](TODOList.md)。

## 技术栈

- **后端**：JDK 25（LTS）、Spring Boot 4.1.2（Jackson 3 / `spring-boot-flyway`）、MyBatis-Plus（boot4 starter）、Sa-Token 1.46（boot4 + Redis）、Flyway、Apache MINA SSHD（OFD SFTP）、springdoc-openapi、Actuator / Prometheus
- **前端**：Vue 3.5、TypeScript 5.9、Vite 7、Pinia 3、Element Plus 2.10、ECharts 6
- **存储与中间件**：MySQL 8.4（`utf8mb4`）、Redis 7（会话、分布式锁、验证码与防重放 Nonce）

## 工程结构与依赖链

Maven 多模块单向依赖链（禁止循环依赖，三方版本统一由 `sam-dependencies` BOM 管理）：

```text
sam-invest (聚合根 pom.xml)
├── sam-dependencies   BOM 版本清单
├── sam-common         统一返回/异常/分页/审计基类/号段服务 SerialService/加密工具
├── sam-system         用户/角色/菜单/字典/多源交易日历/双人复核/实时事件与SSE/安全策略
├── sam-customer       客户档案、资金账户、四要素实名认证
├── sam-product        基金产品、A/B/C份额费率、净值源适配层(NavSource)、净值更正
├── sam-trade          委托订单、基金转换、定投(AIP)、费率计算、风控规则与黑名单证据
├── sam-settlement     缴款/返款清算单、银行流水、三方对账、多银行网关适配器、跨日退票冲正、多法人账套与复式凭证
├── sam-holding        客户持仓（行锁原子变更）与每日持仓快照
├── sam-ta             TA 确认登记、份额台账、巨额赎回、货基结转、费用计提、日终批处理、OFD/SFTP
├── sam-dividend       分红方案与明细、红利所得税代扣、XD 除息净值校核
├── sam-dashboard      工作台聚合、盘中/资金异常监控、告警、反洗钱报送(AML)、统一导出中心
└── sam-server         装配入口、Flyway、application.yaml 与 db/init/ 初始化脚本

web/                   Vue 3 前端工程（Vite 代理 /api → http://127.0.0.1:48080）
scripts/               全链路自动化验证、并发、压测与备份恢复演练脚本
.github/workflows/     CI 门禁（SQL 完整性、防凭据泄露、Maven 构建单测、前端类型检查与构建）
```

依赖方向：`sam-common → sam-system → sam-customer → sam-product → sam-trade → sam-settlement → sam-holding → sam-ta → sam-dividend → sam-dashboard → sam-server`。

## 核心设计约定

1. **金额与精度**：金额一律使用 MySQL `BIGINT` / Java `Long` 存储「分」（严禁 `double`/`float`/`BigDecimal` 表示金额）；份额、净值、每份分红使用 `DECIMAL(26,8)` + `BigDecimal`，费率使用 `DECIMAL(6,4)`。前后端传输 `Long` 统一序列化为 String，前端分↔元转换统一走 `web/src/utils/money.ts`。
2. **状态机守卫**：订单、清算单、分红方案流转必须走条件更新守卫（`UPDATE ... WHERE status = 期望原态`）并写流转日志，禁止整实体 `updateById` 覆盖并发状态。
3. **持仓原子性与锁序**：持仓变更统一走 `HoldingService.lockOrCreateHolding`（`SELECT ... FOR UPDATE`）→ `applyDelta`，锁序恒为「持仓行 → 订单行」，台账 `after_shares` 在行锁内计算。
4. **批量事务隔离**：批量确认等逐单业务禁止包入单一外层大事务，须每单独立事务 + `try/catch` 隔离，并保留未完成状态恢复扫描。
5. **号段与幂等**：单号统一走 `SerialService`（`biz_serial` 行锁步进，初始化/清理后需对齐业务表存量最大号，见 [01_init_dml.sql](sam-server/src/main/resources/db/init/dml/01_init_dml.sql)）；写操作入口支持客户端幂等键兜底。
6. **Service / Manager 分层**：`@Transactional` 仅允许出现在 `service.manager.*Manager` 与 `SerialService`，参数校验、锁获取、Redis 与外部 HTTP 调用必须在事务外完成。

## 快速开始

### 环境要求

- JDK 25、Maven 3.9+、MySQL 8.4、Redis 7、Node.js 20.19+

### 1. 初始化数据库

在 MySQL 中创建 `sam_invest` 库后，依次执行 `db/init/` 下整理好的全量脚本：

1. [建表脚本（58 张表）](sam-server/src/main/resources/db/init/ddl/01_init_ddl.sql)
2. [初始化数据脚本](sam-server/src/main/resources/db/init/dml/01_init_dml.sql)

> 数据库凭据支持通过环境变量 `SAM_DB_URL`、`SAM_DB_USERNAME`、`SAM_DB_PASSWORD` 及 `SAM_REDIS_*` 注入（或本地放在被 `.gitignore` 忽略的 `config/application.yaml` 中），严禁将真实密码提交进仓库。

### 2. 启动后端与前端

```bash
# 1. 构建后端（默认仓库不可达时加 -s mvn-settings.xml）
mvn -s mvn-settings.xml -DskipTests clean install

# 2. 启动后端服务（端口 48080；接口文档：http://127.0.0.1:48080/swagger-ui/index.html）
java -jar sam-server/target/sam-server.jar

# 3. 启动前端（默认 5173；端口被占时可指定 --port 5175）
cd web && npm install
npm run dev
```

> 自动化测试如需免识别图形验证码，可在本地启动时设置环境变量 `SAM_CAPTCHA_TEST_BYPASS=true`（前端将自动填入 `9999` 并校验放行；`prod` 环境强制禁用）。

### 3. Docker Compose 一键拉起

[docker-compose.yml](docker-compose.yml) 已集成 MySQL 8.4（首次启动自动挂载 `db/init/ddl` 与 `db/init/dml` 初始化）、Redis 7 与后端服务：

```bash
docker compose up -d
cd web && npm install && npm run dev -- --port 5175
```

## 内置账号与角色

| 账号 | 密码 | 角色 | 权限说明 |
|---|---|---|---|
| `admin` | `admin123` | 超级管理员（`super_admin`） | 全部权限（`*`） |
| `sam_ops` | `sam@2026` | 超级管理员（`super_admin`） | 运营演示全权限 |
| `trade01` | `sam@2026` | 交易岗（`trade_ops`） | 客户、产品、委托交易、定投、持仓、分红及复核提交 |
| `settle01` | `sam@2026` | 清算岗（`settle_ops`） | 清算单据、银行流水、对账、资金网关配置、退票冲正 |
| `ta01` | `sam@2026` | TA 登记岗（`ta_ops`） | 份额确认、红冲调账、产品生命周期、日终批处理、OFD 报盘 |
| — | — | 合规风控岗（`compliance_ops`） | 风控规则/黑名单、双人复核、盘中与资金异常监控、AML 报送（预置角色，可按需绑定用户） |
| — | — | 财务会计岗（`finance_ops`） | 多法人账套与凭证、试算平衡、对账单/凭证导出、只读查询清算与 TA（预置角色，可按需绑定用户） |

> 种子数据均为虚构演示数据（产品代码采用 `9xxxxx` 号段），生产上线前请修改默认密码并清理测试主数据。

## 自动化验证脚本

> 以下脚本会写入测试业务数据，请在隔离演示库运行（`verify-all.mjs` 会自动重建隔离测试库）。

```bash
node scripts/verify-all.mjs                        # CI 同源全链路：静态门禁 + db/init 初始化 + P0/P1/P2 + 并发 + 压测
node scripts/p0-settlement-test.mjs                # 资金指令断连恢复、正式净值与 OFD 回盘、对账防重与日终差异
node scripts/p03-p04-test.mjs                      # TraceId/Prometheus/风控证据、RSA2 防重放、外接 TA 01->02/03/04、持仓快照
node scripts/p1-monitor-risk-export-test.mjs       # SSE 断线游标补拉、盘中异常与告警 Webhook、风控规则/黑名单、导出审计
node scripts/p1-ofd-protocol-sftp-test.mjs         # OFD A1/A2/05/06 定长 GBK、OFDINDEX 校验与 SFTP/LOCAL_DIR 自动收发
node scripts/p1-fee-mf-dividend-test.mjs           # C 类销售服务费、快照补跑、货基结转、红利税代扣与 XD 除息校核
node scripts/p1-gateway-bounce-reversal-test.mjs   # 工行/支付宝/银联适配协议、跨日退票全自动冲正与余额追回
node scripts/p2-lifecycle-test.mjs                 # 募集成立门槛/失败退款、二阶段产品清盘冻结与复核归零
node scripts/p2-compliance-multibook-test.mjs      # 多法人账套隔离、资金异常扫描与 AML LVTR/STR XML 报送
node scripts/concurrency-test.mjs                  # 11 项并发竞态断言（单号唯一、幂等、超额赎回、分红双发、批量隔离、零差异）
node scripts/load-test.mjs                         # 50 并发下单 + 200 单批量确认登记吞吐
powershell -ExecutionPolicy Bypass -File scripts/backup-restore-drill.ps1 # MySQL + Redis 备份与隔离恢复核对（Linux 用 .sh）
```

## 相关文档

- 生产待完善与后续规划：[TODOList.md](TODOList.md)（历史阶段归档见 [TODO.md](TODO.md)）
- 开发与 AI 协作规范：[AGENTS.md](AGENTS.md)
- 贡献指南：[CONTRIBUTING.md](CONTRIBUTING.md)
- 开源协议：[Apache-2.0](LICENSE) © SAM Contributors
