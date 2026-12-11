# 贡献指南（Contributing）

感谢关注 SAM（Smart Asset Manage）！欢迎以 Issue / Pull Request 的方式参与贡献。

## 提交 Issue

- 描述清楚**业务场景**（申购 / 赎回 / 清算 / TA 登记 / 分红……）与**期望行为 vs 实际行为**
- 涉及金额/份额的问题请附上：操作步骤、接口请求（脱敏后）、相关日志
- 缺陷报告请注明复现环境（JDK / MySQL / 浏览器版本）

## 提交 Pull Request

1. Fork 仓库，从 `master` 拉出功能分支（`feat/xxx`、`fix/xxx`）
2. 遵循仓库根目录 `AGENTS.md` 中的**代码约定**——尤其是：
   - 状态机推进必须用条件更新守卫 + 落日志
   - 持仓变更必须走 `lockOrCreateHolding` 行锁
   - 单号必须走 `SerialService`，禁止 count+1
   - 金额一律 `Long`（分，中间运算用 `MoneyUtil` 以元 HALF_UP 取分）、更新一律定向列
3. 涉及并发/资金正确性的改动，必须通过验证脚本：
   ```bash
   # 后端启动后
   node scripts/concurrency-test.mjs   # 11 项并发断言需全绿
   node scripts/load-test.mjs
   ```
4. 涉及表结构的新增 Flyway 迁移 `V<N>__desc.sql`（不可修改已发布迁移）；号段/计数类基础数据变更必须与存量对齐（参照 V9）
5. 提交信息建议格式：`<type>(<scope>): <subject>`，如 `fix(ta): 赎回确认并发下持仓透支`

## 安全

- 发现安全漏洞请**不要**直接开公开 Issue，通过仓库维护者私信/邮件反馈
- 严禁向仓库提交任何真实凭据（数据库密码、令牌、客户数据）；配置一律走环境变量（见 `sam-server/src/main/resources/application.yaml` 的 `SAM_DB_*` 占位）

## 许可证

提交即表示同意以 Apache-2.0 许可证授权你的贡献（详见 LICENSE）。
