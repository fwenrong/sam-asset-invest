# AGENTS.md — SAM（Smart Asset Manage）开发指南

本文件面向在本仓库工作的 AI 编码代理与工程师，描述项目结构、构建命令、代码约定与已知坑。

## 项目概述

**SAM（Smart Asset Manage / 汇盈通）** 面向金融机构场外基金运营，覆盖申购、赎回、基金转换、定投、分红、资金清算、TA 份额登记和持仓。委托受理、资金结果和份额确认分别按各自的业务状态推进。

- 后端：JDK 25 + Spring Boot 4.1.2 + MyBatis-Plus（boot4 starter）+ MySQL 8.4 + Flyway + Redis，Maven 多模块
- 前端：Vue 3 + TS + Element Plus + Pinia + ECharts，位于 `web/`
- 功能现状和上线优先级见 [README.md](README.md#生产上线待完善)

## 常用命令

```bash
# 后端全量构建（BOM 需先安装；-s 指定项目内镜像配置，默认仓库可达时可省略）
mvn -s mvn-settings.xml -DskipTests clean install

# 初始化 MySQL 基线并启动 Redis 后，启动后端（端口 48080）
java -jar sam-server/target/sam-server.jar

# 前端（默认端口 5173 被占时指定端口）
cd web && npm install
npm run dev -- --port 5175
npm run build        # vue-tsc 类型检查 + vite 构建

# 并发/负载验证（需后端已启动）
node scripts/concurrency-test.mjs
node scripts/load-test.mjs
```

## 模块结构与依赖链

```
sam-dependencies（BOM）→ sam-common → sam-system → sam-customer → sam-product
→ sam-trade → sam-settlement → sam-holding → sam-ta → sam-dividend → sam-dashboard → sam-server
web/（前端，独立 npm 工程）
```

- 包名根：`com.sam.invest.<module>`；Mapper 根：`com.sam.invest.<module>.dal.mysql`（启动类 `@MapperScan("com.sam.invest.**.dal.mysql")`）
- 新模块必须挂在依赖链末端并加入根 `pom.xml` 与 `sam-server` 依赖；禁止循环依赖
- 三方版本只在 `sam-dependencies/pom.xml` 声明；MyBatis-Plus 必须用 `mybatis-plus-spring-boot4-starter`（勿混用 boot3 版）

## 代码约定（违反会导致真实生产缺陷）

1. **金额/份额/净值**：金额一律 **`BIGINT` 存"分"、Java 一律 `Long`**（数据库基线已统一为分，禁 double/float/BigDecimal 表示金额）；份额/净值/每份额分红等"单位值"保持 `DECIMAL(26,8)` + `BigDecimal`，费率保持 `DECIMAL(6,4)`。金额与单位值混算以元（scale 2、HALF_UP）为中间量，结果经 `MoneyUtil.toFen()` 取分为止；金额展示串用 `MoneyUtil.toYuanPlain()`。传输层：`Long` 经全局 `Long→String` 序列化为 JSON 字符串（Jackson 模块 `sam-invest-web`，见 `sam-server` 的 `WebConfig`），前端分↔元唯一入口 `web/src/utils/money.ts`（展示一律元）
2. **状态机**：订单/清算单/分红方案的状态推进必须用条件更新守卫（`UPDATE ... WHERE status=期望原态`，0 行即冲突报错），并追加日志表（`trade_order_log`）；禁止读-改-写整实体 `updateById`（会覆盖并发变更的状态），必须定向列更新（`LambdaUpdateWrapper.set`）
3. **持仓变更**：必须经 `HoldingService.lockOrCreateHolding`（`SELECT ... FOR UPDATE`）→ `applyDelta`；锁序恒为 持仓行 → 订单行；台账分录 `afterShares` 在行锁内计算
4. **批量处理**：不要把逐单业务包进一个整体事务（内层异常标记 rollback-only，即使 catch 提交仍抛 `UnexpectedRollbackException`）；每单独立事务 + try/catch 隔离，参照 `TaServiceImpl.batchConfirm`，并保留恢复扫描（CONFIRMED 未登记）
5. **单号**：`SerialService.nextFormatted(dateKey(prefix), width)`；禁止 count+1 取号。`biz_serial` 号段行的 current_value **必须 ≥ 业务表存量最大号**（对齐写法见 `db/init/dml/01_init_dml.sql`）——落后会重放撞号
6. **幂等**：写操作入口尽量带客户端幂等键（参照 `trade_order.client_req_id`：查已有 → insert 捕获 DuplicateKey 回查返回）
7. **统计**：跨行聚合用 SQL GROUP BY（参照 `ShareLedgerEntryMapper.aggregateShares` / `SettlementBillMapper.aggregateByBizStatus`），禁止全表加载
8. **外部依赖接口化**。沿用 `BankGatewayAdapter`、`NavSource`、`FeeCalculator`。银行适配器接入时验证渠道幂等、异步回执和对账行为，净值适配器接入时验证来源和适用净值日。
9. **错误码分段**：每模块独立 `ErrorCodeConstants`，按模块分段（system 1-002、customer 1-003、product 1-004、trade 1-005、settlement 1-006、holding 1-007、ta 1-008、dividend 1-009）
10. **Service / Manager 分层与最小原子事务原则**：`service.manager.*Manager` 作为**最小原子数据库事务**的唯一载体（`@Transactional` / `PROPAGATION_REQUIRES_NEW` 仅出现在 `*Manager` 与基础设施 `SerialService`）；禁止在 `*ServiceImpl`、`ExportCenterService`、`*PortImpl` 内直接持有事务模板或 `@Transactional`。所有前置参数校验与组装、权限检查、分布式锁获取、Redis 访问（`TradeCalendarService`、防重放 Nonce）以及外部 HTTP 调用（`BankGatewayAdapter`、`NavSource`、Webhook 推送、四要素核验）必须在事务外完成，参数准备就绪后再调用 `*Manager` 执行最小原子事务提交（在 `Manager` 内仅做行锁/条件状态更新守卫与必要的关联落库）。

## 数据库迁移（Flyway）

- 新库先创建目标 schema，再依次执行 `sam-server/src/main/resources/db/init/ddl/01_init_ddl.sql` 和 `sam-server/src/main/resources/db/init/dml/01_init_dml.sql`。初始化数据含演示账号与虚构主数据，真实环境单独准备所需的系统数据。
- Flyway 启动时对已初始化的库建立版本 `0` 基线，后续增量放在 `sam-server/src/main/resources/db/migration/V<N>__desc.sql`，从 `V1` 起编号。已发布迁移通过新增版本演进。
- 新增表默认带审计四字段 + `deleted` 逻辑删除位；关联用 ID，不用物理外键
- **号段和计数类基础数据变更须与存量数据对齐**。初始化号段时，用业务表最大号校准 `biz_serial`。
- `application.yaml` 的 `createDatabaseIfNotExist=true` 只创建 schema。建表和初始化数据由上述基线脚本完成。

## 权限模型

- Sa-Token 路由拦截（`SaTokenConfig`，登录态全拦截 + 白名单）+ `@SaCheckPermission` 方法级
- 权限数据源：`SaPermissionImpl` → `AdminMenuService`（菜单表 `sys_menu.type=B` 的 permission 字段）
- `super_admin` 角色持有 `*` 通配；岗位角色（trade_ops/settle_ops/ta_ops）按 `sys_role_menu` 绑定菜单与按钮
- 前端按钮显隐用 `useUserStore().hasPerm('xxx')`；新增按钮权限需补迁移 INSERT `sys_menu`

## 已知坑（踩过的）

1. **Windows 下重建前必须先杀 48080 进程**——运行中的 jar 被锁，`spring-boot:repackage` 会 rename 失败
2. **Git Bash 里 `curl -d` 发中文 JSON 是 GBK**，后端 UTF-8 解析报 `Invalid UTF-8 middle byte`——测试用 UTF-8 文件 + `--data-binary @file`，或直接用 node fetch（`.research/*.mjs`）
3. **Spring `allowedOriginPatterns` 不支持 `[3-9]` 字符段**（静默拒绝）——用 `http://localhost:*` 通配
4. **SB4 模块化**：Flyway 自动配置在独立 artifact `spring-boot-flyway`；Jackson 是 Jackson 3（`tools.jackson` 包，自定义序列化用 `JsonMapperBuilderCustomizer` + SimpleModule）
5. **JDK 23+ 默认关闭隐式注解处理**——Lombok 必须显式 `<proc>full</proc>`（已在 BOM 配置）
6. **Vite HMR 偶发模块图陈旧**（新增 export 后导航报 "does not provide an export"）——重启 dev server 清缓存；路由层已挂 `router.onError` 防静默中断
7. **新库/新前缀首日**：`biz_serial` 行由取号时自动初始化；若手工清理过数据，需参照 `db/init/dml/01_init_dml.sql` 同步对齐号段，否则重放撞号
8. **DB 排查**：用数据库客户端直查（biz_serial / flyway_schema_history / 业务表）；敏感诊断逻辑不要以宽权限端点形式留在代码里
9. **模块直接引用依赖必须显式声明**：例如 `sam-server` 的 `SaTokenConfig` 直接引用 `SaInterceptor`，必须在 `sam-server/pom.xml` 显式声明 `sa-token-spring-boot4-starter` 与 `sa-token-spring-boot-webmvc-v3v4-common`，否则 IDEA JPS 或单模块编译会报 `程序包 cn.dev33.satoken.interceptor 不存在`。Windows 下若 `48080` 偶发被 WSL2/WinNAT 保留端口占块，可用 `--server.port=38080` 配合环境变量 `SAM_BASE_URL=http://127.0.0.1:38080` 验证

## 验证基线（必备开发流程）

**任何后端、配置、依赖或 Flyway 迁移改动完成后，启动验证为必备流程，不可仅停留在编译通过：**

1. **JDK 25 全量构建**：`mvn -s mvn-settings.xml -DskipTests clean install`（前端：`cd web && npm run build`）
2. **JDK 25 真实启动验证**：确认本地 MySQL 8.4 已初始化且 Redis 可连通，再执行 `java -jar sam-server/target/sam-server.jar`（确认 Flyway 校验或迁移成功，日志输出 `Started InvestServerApplication`）
3. **脚本回归全绿**：
   - 推荐一键全链路编排（静态审计 + 空库 `db/init/` 初始化 + 启动服务端 + 全量 P0/P1/并发/压测）：`node scripts/verify-all.mjs`（按需加 `SAM_RUN_BACKUP_DRILL=true` 并指定 `SAM_REDIS_PORT`）
   - `node scripts/concurrency-test.mjs`（11 项断言：20 并发下单唯一、幂等重放、超额赎回竞态、分红双发竞态、批量失败隔离、日终核对零差异）
   - `node scripts/load-test.mjs`（50 并发下单 + 150 单确认登记吞吐）
   - 涉及清算、正式净值或日终对账时，在新演示库运行 `node scripts/p0-settlement-test.mjs`。并发和负载脚本使用已录入申请日正式净值的演示库。
   - 本地有 `.research/flow-test.mjs` 时运行 `node .research/flow-test.mjs`（产品双账户与银行流水自动、人工匹配）。该脚本位于 `.gitignore` 忽略目录，干净检出需单独取得脚本。
   压测暴露过的问题：单号竞态、持仓丢失更新、超额透支、分红双发、批量回滚陷阱——回归必须全绿。


### 交易链路验收场景

实现 [生产上线待完善](README.md#生产上线待完善) 中的任务时，按改动覆盖下列场景。资金、份额和日终场景使用隔离测试库与模拟或联调渠道，记录订单号、清算单号、渠道流水号和业务日期，便于核对结果。

| 改动范围 | 需要验证的场景与结果 |
|---|---|
| 银行出款、代扣、充值和提现 | 并发提交、渠道已受理但响应超时、本地进程在渠道受理后重启。以稳定的渠道幂等键关联回调、查单及对账，重复或迟到回执只入账一次，退款和退票可核对到原业务。重点检查 `SettlementServiceImpl` 和 `BankGatewayServiceImpl` 中本地状态更新与外部调用的先后顺序。 |
| 正式净值、TA 确认和回盘 | 截点前后、节假日、适用净值缺失、模拟净值、净值更正、重复或部分失败的回盘。缺少产品规则要求的正式净值时保留待确认状态，完成确认和登记后可追溯净值来源及版本，重复回盘只生成一次有效登记。 |
| 资金对账与日终 | 未达账、错金额、退票、外部回执迟到、部分失败与按业务日补跑。核对网关、清算单、客户资金流水、银行流水、份额台账与持仓，确认差异会进入待处理状态，重复补跑后资金和份额结果保持一致。 |
| 权限与风控 | 验证经办人无法复核自己的操作，跨数据范围访问被拒绝，关键人工调整留有原因、前后值和操作人。风控规则变更后可按下单时的规则和证据复核原结论。 |
| 实时状态与恢复 | 对改动的状态链路验证工作台更新时效、断线或重启后的补拉，核对重复、乱序及遗漏事件。数据库改动同时验证空库初始化、从受支持版本升级和恢复后的未完成业务。 |

## 开源红线（提交前必查）

1. **真实凭据严禁入库**：数据库密码走 SAM_DB_URL / SAM_DB_USERNAME / SAM_DB_PASSWORD 环境变量占位（application.yaml 已配置默认空值）；本地含真实密码的配置放不入库文件
2. **公司/个人信息匿名化**：内网域名、公司名、真实客户数据、邮箱不得出现在任何文件
3. **种子数据全部虚构**：客户/产品均为演示数据（产品代码 9xxxxx 段），新种子沿用此规则
4. 提交前执行：`grep -rn "密码|password.*=.*[^{}$]" --include="*.yaml" sam-server/src/main/resources/` 人工复核
