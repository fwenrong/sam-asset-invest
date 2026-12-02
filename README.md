# SAM · Smart Asset Manage（汇盈通 · 实时投资交易管理系统）

![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)
![JDK](https://img.shields.io/badge/JDK-25-orange.svg)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.2-green.svg)
![MySQL](https://img.shields.io/badge/MySQL-8.4-blue.svg)

面向金融机构基金运营（交易录入 / 清算 / TA 登记）的实时投资交易管理系统。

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
| 交易管理 | 申购/赎回下单（幂等键防重）、订单状态机、撤单、状态时间线、类型页签 + 状态筛选 + 保存视图、批量份额确认 |
| 资金清算 | 缴款单/返款单双页签、到账确认与划款执行（联动订单状态）、划款通道 + 通道流水、清算 KPI |
| 份额登记（TA） | T+1 批量确认登记、单笔确认/登记、份额台账（期初→变动→期末）、日终核对（台账重算 vs 持仓表）、今日汇总 |
| 持仓查询 | 客户×产品持仓、市值/浮盈实时计算（红涨绿跌 + 符号/百分比双重表达） |
| 分红管理 | 方案状态链（预案→公告→生成明细→发放）、现金分红（联动返款单）、红利再投（联动 TA 确认与台账） |
| 系统管理 | 用户/角色/菜单（RBAC）、按钮级权限、岗位分离（交易岗/清算岗/TA 岗） |

## 技术栈与关键组件

- **后端**：Spring Boot 4.1.2（Jackson 3 / Flyway 独立模块）、MyBatis-Plus `mybatis-plus-spring-boot4-starter`、Sa-Token 1.46（boot4 starter，内存会话，多实例部署时切 Redisson）、Flyway 12、springdoc-openapi
- **前端**：Vue 3.5 + TS + Vite + Pinia + Element Plus + ECharts，视觉 Token 见 `web/src/styles/tokens.css`
- **数据库**：MySQL 8.4，`utf8mb4`，Flyway 管理迁移（`sam-server/src/main/resources/db/migration`）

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
5. **单号**：一律走 `SerialService`（`biz_serial` 号段表，事务内行锁步进），禁止 count+1。**号段行初始化/漂移后必须与存量最大号对齐**（参见 V9 迁移）——号段值落后于业务表会重放撞号。
6. **幂等**：下单携带 `client_req_id`（唯一约束兜底，重复提交返回既有订单）；缴款/返款单、分红明细以唯一键防重。
7. **禁止整实体回写**：并发下会把读取时的旧状态覆盖回去；更新必须定向列（LambdaUpdateWrapper set）。
8. **聚合优先**：跨行统计（日终核对、清算 KPI）用 SQL `GROUP BY`，禁止全表加载进内存。
9. **审计与删除**：逻辑删除 `deleted` + 审计四字段由 MyBatis-Plus 自动填充（无会话上下文记为 `system`）。
10. **适配层**：外部依赖全部接口化——银行划款 `BankChannel`（内置 mock）、净值源 `NavSource`（内置 mock）、费率 `FeeCalculator`（外扣法）。

## 快速开始

环境要求：JDK 25、Maven 3.9+、MySQL 8.4、Node 20.19+（或直接用 Docker，见下）。

```bash
# 1. 数据库：应用首次启动自动建库建表
#    数据源在 sam-server/src/main/resources/application.yaml
#    （URL 含 createDatabaseIfNotExist=true，Flyway 自动执行 V1..V9 迁移；
#     凭据默认 root/空，生产用环境变量 SAM_DB_URL / SAM_DB_USERNAME / SAM_DB_PASSWORD 覆盖）

# 2. 后端
mvn -s mvn-settings.xml -DskipTests clean install
java -jar sam-server/target/sam-server.jar          # 端口 48080
#    接口文档：http://127.0.0.1:48080/swagger-ui/index.html

# 3. 前端
cd web && npm install
npm run dev -- --port 5175                          # http://localhost:5175（/api 代理到 48080）
```

**Docker 一键启动**（MySQL + 后端，含自动建库与迁移）：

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
node scripts/concurrency-test.mjs   # 11 项并发断言：单号唯一/幂等/超额赎回竞态/分红双发/批量失败隔离/日终核对
node scripts/load-test.mjs          # 50 并发下单 + 150 单确认登记吞吐
```

## 参与贡献

欢迎 Issue 与 Pull Request，贡献流程与代码约定见 [CONTRIBUTING.md](CONTRIBUTING.md)；面向 AI 编码代理的工程指南见 [AGENTS.md](AGENTS.md)。

## 许可证

[Apache-2.0](LICENSE) © SAM Contributors。允许商用、修改、分发，附带专利授权条款。
