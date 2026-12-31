# 法律论证标注与教学支持系统

[正式标注](docs/api/formal.md)按团体分配文书，经切分复核、要素复核和关系标注后，由裁定员对照多份稿件定稿。[教学练习](docs/api/teaching.md)按班级发放，学生逐篇交卷，教师公布答案并查看统计。两边共用[标注规则和图示](docs/api/annotation.md)，账号、会话、文书和业务数据按系统和组织隔离。

## 本地启动

使用 JDK 17 及以上、MySQL 8.0 和 Node.js 22.12 及以上。下面是仓库根目录下的 PowerShell 命令。本次验证使用 JDK 21、Node.js 24 和 MySQL 8.0。安装了 Maven 也可以用 mvn 代替仓库内的 Maven Wrapper。

### 1. 创建空库

```powershell
mysql -u root -p -e "CREATE DATABASE legal_dev CHARACTER SET utf8mb4 COLLATE utf8mb4_bin"
mysql -u root -p --default-character-set=utf8mb4 legal_dev -e "SOURCE server/sql/01-platform.sql"
mysql -u root -p --default-character-set=utf8mb4 legal_dev -e "SOURCE server/sql/02-annotation.sql"
mysql -u root -p --default-character-set=utf8mb4 legal_dev -e "SOURCE server/sql/03-formal.sql"
mysql -u root -p --default-character-set=utf8mb4 legal_dev -e "SOURCE server/sql/04-teaching.sql"
```

已有数据库先核对表结构。如果旧版教学表的 kind 只有 answer 和 exercise 两种取值，请先备份并执行 [补练迁移脚本](server/sql/migrations/add-retry.sql)。已有集成库也需执行 02 和 04 脚本以新增指南及建班授权表。服务默认连接 localhost 的 3306 端口和 legal_dev 库。可设置 `LEGAL_DB_URL` 覆盖 JDBC 地址，保留 `connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true`。通过 `LEGAL_DB_USERNAME` 和 `LEGAL_DB_PASSWORD` 设置用户名和密码。

### 2. 构建前端和服务

```powershell
$env:LEGAL_DB_USERNAME = 'root'
$env:LEGAL_DB_PASSWORD = Read-Host '本机 MySQL 口令' -MaskInput
npm --prefix web ci
npm --prefix web run build
.\server\mvnw.cmd -f server/pom.xml clean package
$jar = 'server/target/legal-annotation-server-0.1.0-SNAPSHOT.jar'
```

`-MaskInput` 使用 PowerShell 7.1 及以上。Maven 将 web/dist 复制进 JAR，更新界面后按同样顺序重建。单独开发前端时参见 [web/README.md](web/README.md)。

### 3. 准备账号并启动

空白演示库可以一次性初始化八个测试身份。重复执行会重置这些测试账号的密码。正式开通账号、审核注册和重置密码使用[维护命令](docs/api/common.md)。

```powershell
$env:LEGAL_TEST_PASSWORD = Read-Host '演示账号共用口令，至少八位' -MaskInput
java -jar $jar --legal.admin.command=seed-test-identities "--legal.admin.password=$env:LEGAL_TEST_PASSWORD"
java -jar $jar --server.address=127.0.0.1
```

打开 [本机首页](http://127.0.0.1:8080/)。端口由 `LEGAL_SERVER_PORT` 控制。[健康检查](http://127.0.0.1:8080/api/health)返回服务状态。

- 正式标注进入甲团。用 `admin@test.local` 导入文书并创建、启动任务，指定 `ann1@test.local` 与 `ann2@test.local` 标注，`cur1@test.local` 复核和定稿。每轮两人交齐后，裁定员才能看到候选稿。管理员从结果输出下载归档。
- 教学系统用 `teacher@test.local` 新建班级，从成员页复制班级码。用 `stu1@test.local` 和 `stu2@test.local` 加入。教师在文书库导入材料，提交标准答案并发布练习。学生交卷后从我的成绩查看已公布的答案。公布后停止正式提交，学生可在成绩页独立补练。
- 同时扮演同一系统的多人时使用不同浏览器配置文件，避免共享登录会话。演示账号仅供本机测试。

## 回归测试

1. `npm --prefix web test` 运行前端单测。后端运行 `.\server\mvnw.cmd -f server/pom.xml test`。启用真实账号集成测试时，用 `LEGAL_TEST_DB_URL`、`LEGAL_TEST_DB_USERNAME` 和 `LEGAL_TEST_DB_PASSWORD` 指向按上面步骤另建的空测试库。**账号集成测试会清空测试库的账号、成员、文书等表，必须与开发库和演示库分开。**
2. `server/scripts/test-formal-stage1.ps1` 运行纯 JDK 检查。运行 `pwsh -File server/scripts/test-formal-integration.ps1 -PlatformOnly` 可在临时 MySQL 实例复现双域会话、双篇正式流程、文书并发和交接验收。追加的锁等待测量和正式模块独立回归见 [联调说明](docs/formal/integration-checks.md)。
3. 在本地演示服务启动后，另开终端，按以下顺序运行接口和浏览器验收。接口用例创建班级、任务及导出记录，浏览器用例读取这些记录，并通过界面再完成一篇文书。每轮均会新增演示数据。

```powershell
$env:LEGAL_TEST_PASSWORD = Read-Host '演示账号口令' -MaskInput
$env:LEGAL_SERVER_PORT = '8080'
$env:WEB_PORT = $env:LEGAL_SERVER_PORT
$env:PLAYWRIGHT_CHANNEL = 'msedge'
npm --prefix web run test:api
npm --prefix web run test:browser
```

未安装 Edge 时可以在 web 目录运行 `npx playwright install chromium`，并移除 `PLAYWRIGHT_CHANNEL` 环境变量。原 `prototype/` 目录保留作交互对照。
