# 法律论证标注与教学支持系统

对裁判文书「裁判理由」部分进行法律论证结构标注与图示，包含正式标注（团体协作、裁定、导出）与教学练习（班级、标准答案、相似率）两个子系统。前端在 `web/`，后端在 `server/`，静态交互原型保留在 `prototype/` 供对照。

```
server/                 Spring Boot + MyBatis + MySQL 后端
  pom.xml               Maven 工程（JDK 17 编译，Spring Boot 3.5.16，MyBatis 3.0.5）
  sql/01-platform.sql   公共平台表（账号、会话、团体、成员、文书、修订、审计）
  src/main/java/cn/edu/nju/legal/
    common/             公共响应、异常处理、健康检查
    auth/ team/ document/   后续模块
  src/main/resources/   配置与 Mapper XML
  src/test/             测试
web/                    Vue 3 + Vite 前端
prototype/              纯前端静态原型（双击 index.html）
docs/api/common.md      公共接口与平台约定
docs/use-cases/         用例文档与图示
需求/                   需求文档与标注指南
```

## 环境要求

| 组件 | 版本 |
| --- | --- |
| JDK | 17 及以上（工程以 `--release 17` 编译；本机实测 JDK 25） |
| Maven | 使用仓库自带 Maven Wrapper（Apache Maven 3.9.16），无需本机安装 |
| MySQL | 8.0（字符集 `utf8mb4`，排序规则 `utf8mb4_bin`） |
| Node.js | 22.12+ 或 24（仅前端使用） |

## 数据库准备

仓库不保存数据库口令。先创建开发库，再按编号顺序执行脚本（当前只有 `01-platform.sql`，`02`～`04` 由对应模块合入时提交）：

Windows cmd：

```bat
mysql -u root -p -e "CREATE DATABASE IF NOT EXISTS legal_dev CHARACTER SET utf8mb4 COLLATE utf8mb4_bin"
mysql -u root -p legal_dev -e "SOURCE server/sql/01-platform.sql"
```

macOS / Linux：

```sh
mysql -u root -p -e "CREATE DATABASE IF NOT EXISTS legal_dev CHARACTER SET utf8mb4 COLLATE utf8mb4_bin"
mysql -u root -p legal_dev < server/sql/01-platform.sql
```

## 后端配置与启动

连接参数从本机环境变量读取（默认连接 `localhost:3306/legal_dev`、用户 `root`、空密码）：

| 变量 | 说明 | 默认值 |
| --- | --- | --- |
| `LEGAL_DB_URL` | JDBC 连接串（含 UTC 会话时区） | `jdbc:mysql://localhost:3306/legal_dev?useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&allowPublicKeyRetrieval=true&useSSL=false` |
| `LEGAL_DB_USERNAME` | 数据库用户 | `root` |
| `LEGAL_DB_PASSWORD` | 数据库密码 | 空 |
| `LEGAL_SERVER_PORT` | 服务端口 | `8080` |

Windows cmd 示例：

```bat
set LEGAL_DB_USERNAME=root
set LEGAL_DB_PASSWORD=你的本机密码
```

PowerShell 示例：

```powershell
$env:LEGAL_DB_USERNAME = "root"
$env:LEGAL_DB_PASSWORD = "你的本机密码"
```

启动（仓库根目录）：

Windows：

```bat
.\server\mvnw.cmd -f server/pom.xml spring-boot:run
```

macOS / Linux：

```sh
./server/mvnw -f server/pom.xml spring-boot:run
```

健康检查：

```bat
curl.exe -i http://localhost:8080/api/health
```

预期返回 `200` 与 `{"ok":true,"data":{"status":"UP"}}`。

## 测试与构建

```bat
.\server\mvnw.cmd -f server/pom.xml test
.\server\mvnw.cmd -f server/pom.xml package
```

macOS / Linux 使用 `./server/mvnw -f server/pom.xml test` 与 `package`。生产构建产物为 `web/dist/`，部署时由同一站点提供静态文件与 `/api`。

默认 `test` 只跑不依赖数据库的单元测试。需要验证真实 MySQL 时，先在一个独立测试库导入 `01-platform.sql`，再设置环境变量运行（集成测试会在每个用例前清空并重建测试身份，请勿指向开发库或生产库）：

```bat
set LEGAL_TEST_DB_URL=jdbc:mysql://localhost:3306/legal_test?useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&allowPublicKeyRetrieval=true&useSSL=false
set LEGAL_TEST_DB_USERNAME=root
set LEGAL_TEST_DB_PASSWORD=你的本机密码
.\server\mvnw.cmd -f server/pom.xml test
```

## 管理命令行（维护方开通账号 / 测试身份）

打包后可执行一次性管理命令（不启动 Web 服务，使用上方同一组 `LEGAL_DB_*` 环境变量）：

```bat
java -jar server\target\legal-annotation-server-0.1.0-SNAPSHOT.jar --legal.admin.command=seed-test-identities --legal.admin.password=测试口令
java -jar server\target\legal-annotation-server-0.1.0-SNAPSHOT.jar --legal.admin.command=approve-registration --legal.admin.receipt=REG-XXXXXXXX --legal.admin.password=初始密码
```

完整命令、参数与测试身份见 [docs/api/common.md](docs/api/common.md) 第 7 节。测试口令仅用于测试库，仓库不保存任何真实口令。

## 前端

```sh
npm --prefix web ci
npm --prefix web run dev
```

## 接口约定

- 公共约定（响应格式、会话、团体锁、文书修订、时间与编码）：[docs/api/common.md](docs/api/common.md)
- 正式标注接口契约由正式标注模块合入后提供（`docs/api/formal.md`）。

## 当前进度

| 分支 / 模块 | 内容 |
| --- | --- |
| `chore/server-bootstrap`（已提交） | 后端工程骨架、健康检查、`01-platform.sql`、公共约定 |
| `feat/auth-teams`（开发完成，待合入） | 两域会话与 Cookie、正式注册申请、团体创建/入团审核/角色/身份码/转交/解散、成员移交钩子、审计、管理 CLI、测试身份 |
| `feat/web-entry` | 已合入 main：双系统入口、登录与注册申请、组织选择、独立演示工作台 |
| `feat/document-import` | 待开发：文书预览/导入/修订/归档/删除与理由范围提取 |
| 正式标注 `formal/`、`exchange/` | 队友分支开发中，待公共工程与规则模块合入后联调 |
