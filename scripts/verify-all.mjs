#!/usr/bin/env node
/**
 * SAM 全链路自动化验证编排脚本（支持 Windows 本地与 Linux/GitHub Actions CI）
 *
 * 验证顺序：
 *   1. 静态门禁：db/init DDL+DML 完整性、Service/Manager 最小原子事务边界、YAML 凭据脱敏检查
 *   2. （可选）按 SAM_RESET_DB=true 重建隔离数据库并执行 01_init_ddl.sql + 02_init_dml.sql
 *   3. 启动 sam-server.jar（注入临时内存 RSA-2048 密钥与 HMAC Secret，无真实凭据落盘）并等待 /actuator/health
 *   4. 依次执行：p0-settlement-test -> p03-p04-test -> p1-monitor-risk-export-test -> 补录今日正式净值 -> concurrency-test -> load-test
 *   5. （可选）按 SAM_RUN_BACKUP_DRILL=true 执行 MySQL + Redis 备份恢复演练并清理临时库/备份
 */
import { execFileSync, spawn } from 'node:child_process';
import { generateKeyPairSync, randomBytes } from 'node:crypto';
import {
  openSync, closeSync, existsSync, mkdirSync, readFileSync, readdirSync, rmSync,
} from 'node:fs';
import path from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';

const isWin = process.platform === 'win32';
const rootDir = process.cwd();

function resolveJavaBin() {
  if (process.env.SAM_JAVA_BIN) return process.env.SAM_JAVA_BIN;
  if (process.env.JAVA_HOME) {
    const candidate = path.join(process.env.JAVA_HOME, 'bin', isWin ? 'java.exe' : 'java');
    if (existsSync(candidate)) return candidate;
  }
  const winJdk25 = 'C:\\Program Files\\Java\\jdk-25\\jdk-25.0.3\\bin\\java.exe';
  if (isWin && existsSync(winJdk25)) return winJdk25;
  return 'java';
}

function resolveMysqlBin() {
  if (process.env.SAM_MYSQL_BIN) return process.env.SAM_MYSQL_BIN;
  const winMysql = 'D:\\IDETools\\mysql-8.4.7\\mysql-8.4.7-winx64\\bin\\mysql.exe';
  if (isWin && existsSync(winMysql)) return winMysql;
  return 'mysql';
}

function resolveDbPassword() {
  if (process.env.SAM_DB_PASSWORD !== undefined) return process.env.SAM_DB_PASSWORD;
  const localCfg = path.join(rootDir, 'config', 'application.yaml');
  if (existsSync(localCfg)) {
    const raw = readFileSync(localCfg, 'utf8');
    const m = raw.match(/datasource:[\s\S]*?password:\s*(\S+)/);
    if (m) return m[1];
  }
  return '';
}

function walkJavaFiles(dir, out = []) {
  if (!existsSync(dir)) return out;
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) walkJavaFiles(full, out);
    else if (entry.isFile() && entry.name.endsWith('.java')) out.push(full);
  }
  return out;
}

function runStaticChecks() {
  console.log('=== [1/6] Static Checks (DB init, YAML secrets, Manager TX boundary) ===');
  const ddlPath = path.join(rootDir, 'sam-server/src/main/resources/db/init/01_init_ddl.sql');
  const dmlPath = path.join(rootDir, 'sam-server/src/main/resources/db/init/02_init_dml.sql');
  if (!existsSync(ddlPath) || !existsSync(dmlPath)) {
    throw new Error('Missing db/init/01_init_ddl.sql or 02_init_dml.sql');
  }

  // Validate Flyway migration filenames if any incremental migrations exist
  const migDir = path.join(rootDir, 'sam-server/src/main/resources/db/migration');
  if (existsSync(migDir)) {
    const migFiles = readdirSync(migDir).filter((f) => /^V\d+__.+\.sql$/.test(f)).sort();
    console.log(`  db/migration incremental files: ${migFiles.length === 0 ? '(clean, consolidated in db/init)' : migFiles.join(', ')}`);
  }

  // Secret check on packaged resource yamls
  const resDir = path.join(rootDir, 'sam-server/src/main/resources');
  for (const f of readdirSync(resDir)) {
    if (!f.endsWith('.yaml') && !f.endsWith('.yml')) continue;
    const lines = readFileSync(path.join(resDir, f), 'utf8').split(/\r?\n/);
    lines.forEach((line, idx) => {
      if (/^\s*#/.test(line)) return;
      if (/^\s*password\s*:\s*[^${\s"']/.test(line) || /密码/.test(line) && /^\s*password\s*:/.test(line)) {
        throw new Error(`Potential hardcoded credential in ${f}:${idx + 1}`);
      }
    });
  }

  // AGENTS.md Rule 10: @Transactional / TransactionTemplate / PlatformTransactionManager only allowed in service/manager + SerialService
  const modules = readdirSync(rootDir).filter((d) => d.startsWith('sam-') && existsSync(path.join(rootDir, d, 'src')));
  const violations = [];
  for (const mod of modules) {
    for (const file of walkJavaFiles(path.join(rootDir, mod, 'src/main/java'))) {
      const norm = file.replaceAll('\\', '/');
      if (norm.includes('/service/manager/') || norm.endsWith('/SerialService.java')) continue;
      const lines = readFileSync(file, 'utf8').split(/\r?\n/);
      lines.forEach((line, idx) => {
        const trimmed = line.trim();
        if (trimmed.startsWith('//') || trimmed.startsWith('*') || trimmed.startsWith('/*')) return;
        if (trimmed.includes('@TransactionalEventListener')) return;
        if (/(@Transactional\b|TransactionTemplate\b|PlatformTransactionManager\b)/.test(trimmed)) {
          violations.push(`${path.relative(rootDir, file)}:${idx + 1}: ${trimmed}`);
        }
      });
    }
  }
  if (violations.length > 0) {
    throw new Error(`Rule 10 violation (transaction outside Manager):\n${violations.join('\n')}`);
  }
  console.log('  PASS static checks');
}

const port = Number(process.env.SAM_PORT || 38080);
const baseUrl = `http://127.0.0.1:${port}`;
const dbHost = process.env.SAM_DB_HOST || '127.0.0.1';
const dbPort = process.env.SAM_DB_PORT || '3306';
const dbUser = process.env.SAM_DB_USER || 'root';
const dbPass = resolveDbPassword();
const dbName = process.env.SAM_DB_NAME || 'sam_invest_ci';
const redisHost = process.env.SAM_REDIS_HOST || '127.0.0.1';
const redisPort = process.env.SAM_REDIS_PORT || '6379';
const resetDb = (process.env.SAM_RESET_DB || 'true') === 'true';
const dropDbAfter = (process.env.SAM_DROP_DB_AFTER || 'true') === 'true';
const runBackupDrill = (process.env.SAM_RUN_BACKUP_DRILL || 'false') === 'true';
const jarPath = process.env.SAM_JAR_PATH || 'sam-server/target/sam-server.jar';

if (!existsSync(path.join(rootDir, jarPath))) {
  throw new Error(`Missing ${jarPath}. Run "mvn -s mvn-settings.xml -B clean install" first.`);
}

runStaticChecks();

const mysqlBin = resolveMysqlBin();
const mysqlEnv = { ...process.env, ...(dbPass ? { MYSQL_PWD: dbPass } : {}) };

function mysqlQuery(sql, targetDb = '') {
  const args = [
    `--host=${dbHost}`,
    `--port=${dbPort}`,
    `--user=${dbUser}`,
    '--protocol=TCP',
    '--default-character-set=utf8mb4',
    ...(targetDb ? [targetDb] : []),
    '-e',
    sql,
  ];
  execFileSync(mysqlBin, args, { env: mysqlEnv, stdio: 'inherit' });
}

function mysqlSourceFile(targetDb, relFile) {
  const absSql = path.join(rootDir, relFile);
  const content = readFileSync(absSql);
  const args = [
    `--host=${dbHost}`,
    `--port=${dbPort}`,
    `--user=${dbUser}`,
    '--protocol=TCP',
    '--default-character-set=utf8mb4',
    targetDb,
  ];
  execFileSync(mysqlBin, args, { env: mysqlEnv, input: content, stdio: ['pipe', 'inherit', 'inherit'] });
}

if (resetDb) {
  console.log(`=== [2/6] Initializing clean database '${dbName}' from db/init/ ===`);
  mysqlQuery(`DROP DATABASE IF EXISTS \`${dbName}\`; CREATE DATABASE \`${dbName}\` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;`);
  mysqlSourceFile(dbName, 'sam-server/src/main/resources/db/init/01_init_ddl.sql');
  mysqlSourceFile(dbName, 'sam-server/src/main/resources/db/init/02_init_dml.sql');
  mysqlSourceFile(dbName, 'sam-server/src/main/resources/db/init/03_upgrade_existing_schema.sql');
  console.log(`  PASS initialized '${dbName}' from db/init/ (01+02+03)`);
} else {
  mysqlSourceFile(dbName, 'sam-server/src/main/resources/db/init/03_upgrade_existing_schema.sql');
  console.log(`=== [2/6] Using existing database '${dbName}' (SAM_RESET_DB=false, applied 03_upgrade_existing_schema.sql) ===`);
}

const { publicKey, privateKey } = generateKeyPairSync('rsa', {
  modulusLength: 2048,
  publicKeyEncoding: { type: 'spki', format: 'der' },
  privateKeyEncoding: { type: 'pkcs8', format: 'der' },
});
const pubB64 = publicKey.toString('base64');
const privB64 = privateKey.toString('base64');
const taSecret = randomBytes(24).toString('hex');
const alertWebhookSecret = randomBytes(24).toString('hex');
const unionpayCipherKey = randomBytes(16).toString('hex');

const dbUrl = `jdbc:mysql://${dbHost}:${dbPort}/${dbName}?characterEncoding=UTF-8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true&rewriteBatchedStatements=true&cachePrepStmts=true&prepStmtCacheSize=250&prepStmtCacheSqlLimit=2048&useServerPrepStmts=true`;

const ofdStageDir = path.join(rootDir, 'target', 'ofd-stage');
rmSync(ofdStageDir, { recursive: true, force: true });
mkdirSync(ofdStageDir, { recursive: true });

const env = {
  ...process.env,
  SAM_BASE_URL: baseUrl,
  SAM_DB_URL: dbUrl,
  SAM_DB_USERNAME: dbUser,
  SAM_DB_PASSWORD: dbPass,
  SAM_REDIS_HOST: redisHost,
  SAM_REDIS_PORT: redisPort,
  SAM_REDIS_PASSWORD: process.env.SAM_REDIS_PASSWORD || '',
  SAM_GATEWAY_ALLOW_MOCK: 'true',
  SAM_GATEWAY_ICBC_SIGN_TYPE: 'RSA_SHA256',
  SAM_GATEWAY_ICBC_PRIVATE_KEY: privB64,
  SAM_GATEWAY_ICBC_PUBLIC_KEY: pubB64,
  SAM_GATEWAY_ALIPAY_APP_ID: '2026000012345678',
  SAM_GATEWAY_ALIPAY_SIGN_TYPE: 'RSA2',
  SAM_GATEWAY_ALIPAY_PRIVATE_KEY: privB64,
  SAM_GATEWAY_ALIPAY_PUBLIC_KEY: pubB64,
  SAM_GATEWAY_UNIONPAY_MERCHANT_ID: 'UP-MER-001',
  SAM_GATEWAY_UNIONPAY_CIPHER_KEY: unionpayCipherKey,
  SAM_GATEWAY_UNIONPAY_PRIVATE_KEY: privB64,
  SAM_GATEWAY_UNIONPAY_PUBLIC_KEY: pubB64,
  SAM_TA_EXTERNAL_ENABLED: 'true',
  SAM_TA_EXTERNAL_SECRET: taSecret,
  SAM_TA_SFTP_MODE: 'LOCAL_DIR',
  SAM_TA_SFTP_LOCAL_DIR: ofdStageDir,
  SAM_ALERT_WEBHOOK_SECRET: alertWebhookSecret,
  SAM_TEST_RSA_PRIVATE_KEY: privB64,
  SAM_TEST_RSA_PUBLIC_KEY: pubB64,
};

const tmpLogDir = path.join(rootDir, 'target');
mkdirSync(tmpLogDir, { recursive: true });
const serverLogPath = path.join(tmpLogDir, 'sam-server-verify.log');
const logFd = openSync(serverLogPath, 'w');

console.log(`=== [3/6] Starting ${jarPath} on port ${port} (Redis ${redisHost}:${redisPort}) ===`);
const srv = spawn(resolveJavaBin(), [
  '-jar', jarPath,
  `--server.port=${port}`,
  `--spring.data.redis.host=${redisHost}`,
  `--spring.data.redis.port=${redisPort}`,
  `--spring.data.redis.password=${env.SAM_REDIS_PASSWORD}`,
  '--sam.trade.cut-off=23:59',
], { env, stdio: ['ignore', logFd, logFd] });

let failed = false;
try {
  let up = false;
  for (let i = 0; i < 90; i++) {
    if (srv.exitCode !== null) {
      throw new Error(`sam-server exited early with code ${srv.exitCode}. See ${serverLogPath}`);
    }
    try {
      const r = await fetch(`${baseUrl}/actuator/health`);
      if (r.ok) {
        up = true;
        break;
      }
    } catch {}
    await delay(1000);
  }
  if (!up) {
    throw new Error(`Timed out waiting for ${baseUrl}/actuator/health. See ${serverLogPath}`);
  }
  const startupLog = readFileSync(serverLogPath, 'utf8');
  if (!startupLog.includes('Started InvestServerApplication')) {
    throw new Error('Server up check passed but Started InvestServerApplication missing in logs');
  }
  console.log('  PASS server booted and Flyway schema validated cleanly');

  console.log('=== [4/6] Running P0 / P0-3 / P0-4 / P1 Integration Suites ===');
  for (const script of [
    'scripts/p0-settlement-test.mjs',
    'scripts/p03-p04-test.mjs',
    'scripts/p1-monitor-risk-export-test.mjs',
    'scripts/p1-ofd-protocol-sftp-test.mjs',
    'scripts/p1-fee-mf-dividend-test.mjs',
    'scripts/p1-gateway-bounce-reversal-test.mjs',
    'scripts/p2-lifecycle-test.mjs',
    'scripts/p2-compliance-multibook-test.mjs',
  ]) {
    console.log(`\n--> node ${script}`);
    execFileSync(process.execPath, [script], { env, stdio: 'inherit' });
  }

  console.log('\n=== [5/6] Seeding Official NAVs & Running Concurrency / Load Suites ===');
  const loginRes = await fetch(`${baseUrl}/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username: 'admin', password: 'admin123' }),
  }).then((r) => r.json());
  if (loginRes.code !== 0) {
    throw new Error(`Admin login failed: ${JSON.stringify(loginRes)}`);
  }
  const token = loginRes.data.tokenValue;
  const now = new Date();
  const today = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`;
  for (const pid of [2, 3]) {
    const prod = await fetch(`${baseUrl}/product/detail?id=${pid}`, {
      headers: { Authorization: `Bearer ${token}` },
    }).then((r) => r.json());
    const navRes = await fetch(`${baseUrl}/product/nav`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` },
      body: JSON.stringify({ productId: pid, navDate: today, nav: prod.data.nav }),
    }).then((r) => r.json());
    console.log(`  Seed NAV productId=${pid} date=${today} nav=${prod.data.nav} -> code=${navRes.code}`);
  }

  for (const script of ['scripts/concurrency-test.mjs', 'scripts/load-test.mjs']) {
    console.log(`\n--> node ${script}`);
    execFileSync(process.execPath, [script], { env, stdio: 'inherit' });
  }
} catch (err) {
  failed = true;
  console.error('\nVERIFICATION FAILED:', err.message);
  if (existsSync(serverLogPath)) {
    const tail = readFileSync(serverLogPath, 'utf8').split(/\r?\n/).slice(-80).join('\n');
    console.error('\n--- Last 80 lines of server log ---\n' + tail);
  }
  throw err;
} finally {
  if (srv.exitCode === null) {
    srv.kill('SIGTERM');
    await delay(1500);
    if (srv.exitCode === null) srv.kill('SIGKILL');
  }
  closeSync(logFd);
}

if (!failed && runBackupDrill) {
  console.log('\n=== [6/6] Running Backup & Isolated Restore Drill ===');
  const drillEnv = {
    ...process.env,
    SAM_DB_HOST: dbHost,
    SAM_DB_PORT: dbPort,
    SAM_DB_USER: dbUser,
    SAM_DB_NAME: dbName,
    SAM_DB_PASSWORD: dbPass,
    SAM_REDIS_HOST: redisHost,
    SAM_REDIS_PORT: redisPort,
  };
  if (isWin) {
    execFileSync('powershell', [
      '-ExecutionPolicy', 'Bypass',
      '-File', 'scripts/backup-restore-drill.ps1',
      '-DbHost', dbHost,
      '-DbPort', dbPort,
      '-DbUser', dbUser,
      '-DbName', dbName,
      '-RedisPort', redisPort,
    ], { env: drillEnv, stdio: 'inherit' });
  } else {
    execFileSync('bash', ['scripts/backup-restore-drill.sh'], { env: drillEnv, stdio: 'inherit' });
  }
  rmSync(path.join(rootDir, 'backups'), { recursive: true, force: true });
} else {
  console.log('\n=== [6/6] Backup Drill skipped (set SAM_RUN_BACKUP_DRILL=true to run) ===');
}

if (dropDbAfter && dbName !== 'sam_invest') {
  console.log(`Cleaning up temporary verification database '${dbName}'...`);
  mysqlQuery(`DROP DATABASE IF EXISTS \`${dbName}\`;`);
}

if (existsSync(ofdStageDir)) {
  rmSync(ofdStageDir, { recursive: true, force: true });
}
if (existsSync(serverLogPath)) {
  rmSync(serverLogPath, { force: true });
}

console.log('\nALL AUTOMATED VERIFICATION SUITES PASSED CLEANLY!');
