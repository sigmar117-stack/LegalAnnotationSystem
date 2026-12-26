# 正式模块独立联调与验收

本轮在 `chore/formal-integration-checks` 分支进行，基于 `fix/formal-integration`（`ea60066`），同步主分支 `589ce71` 中已合并的前端和用例文档。

## 1. 交付与复现

| 文件 | 用途 |
| --- | --- |
| [formal.openapi.json](../api/formal.openapi.json) | 正式模块 29 个 HTTP 接口的 OpenAPI 3.0.3 契约，可导入 API 协作工具。 |
| [formal.postman_collection.json](../api/formal.postman_collection.json) | 按任务、标注、裁定、交换分类的 29 个请求，附成功状态与回执检查、常用变量和合成请求样例。 |
| [test-formal-integration.ps1](../../server/scripts/test-formal-integration.ps1) | 自动执行契约覆盖检查、原有回归和真实 MySQL 集成测试。 |
| [FormalMysqlIntegrationCheck.java](../../server/test-support/formal/FormalMysqlIntegrationCheck.java) | 真实 SQL、MyBatis 映射、Spring JDBC 事务和完整合成业务流程。 |

环境要求为 Windows、JDK 17、Node.js、Maven、MySQL 8.0。测试依赖单独声明在 `server/test-support/formal/pom.xml`，公共后端可采用自己的正式构建配置。

在仓库根目录执行：

```powershell
pwsh -File server/scripts/test-formal-integration.ps1 -MysqlHome 'C:/Program Files/MySQL/MySQL Server 8.0' -ReportPath './formal-integration-result.log'
```

可用 `-MavenRepository` 指定 Maven 本地缓存；已经解析好依赖时，可传入完整 `-DependencyClasspath`。脚本通过随机临时目录和回环地址独立端口启动 MySQL，确认实际数据目录后仅创建合成测试数据库，完成后清理。无需设置业务数据库密码或访问真实案件数据。

契约检查也可独立执行：

```powershell
node server/test-support/formal/verify-contract.mjs
```

## 2. 验收范围

| 场景 | 检查内容 |
| --- | --- |
| DB-01 | 实际执行 `03-formal.sql`，检查 16 张正式表、四套 Mapper 和 READ COMMITTED 事务级别。 |
| DB-02 | 两篇任务各双人标注、请求重放、跨团隔离、切分退回与要素复核、收齐前禁止查看其他候选。 |
| DB-03 | 正式提交注入审计失败，校验事务回滚；独立指派并发提交、同请求并发重放、成员角色移除与提交互斥。 |
| DB-04 | 裁定来源、争议闭环、逐篇定稿、责任交接失败回滚和交接后旧权限失效。 |
| DB-05 | 双定稿 ZIP/JSON/CSV/XLSX 归档、下载权限、数据库分页、HTTP 二进制响应及 Apache POI 读取三个实际工作表。 |
| DB-06 | Unicode 扩展字符、UTF-16 与码点转换、导入当前切分草稿、精确到期边界。 |
| CAP-01 | 12 篇各超过 10 万码点的合成正文，检验归档清单、全部数据文件摘要、Excel 单元格分段及原文完整还原。 |
| API-01 | 控制器实际 29 条路径与 OpenAPI、Postman 覆盖一致，接口引用与脚本语法正确。 |

测试以合成文书、团体身份和规则实现为输入。数据库连接、SQL、Mapper、Spring 事务以及 ZIP 和 XLSX 文件均实际执行。正式账号授权、v1.2 规则引擎和部署环境的 HTTP 服务仍需由公共模块接线完成。

真实 MySQL 测试发现 `ExchangeMapper.selectArchive` 直接返回 `byte[]` 时，MyBatis 会将它判定为多行数组结果，造成下载阶段类型转换异常。已改为显式单行二进制结果映射，对外下载契约不变。长文本测试还发现高度重复的文本可能触发独立 Excel 读取器的 ZIP 膨胀比限制，因此 XLSX 工作表内部采用无压缩写入，外层导出 ZIP 继续压缩归档。Excel 结构及内容保持原样。

### 本机验收记录

| 检查 | 结果 |
| --- | --- |
| 原阶段 1—4 服务、Spring MVC、MyBatis 与修复回归 | 全部通过。 |
| DB-01 至 DB-06 | MySQL 8.0.46、实际四套 Mapper 及事务端到端通过。 |
| API-01 | 29 条实际控制器路径、OpenAPI 与 Postman 全部一致。 |
| CAP-01 | 12 篇各 100,001 码点的合成文本，73 个 ZIP 条目，生成约 3.09 秒、归档 107,164 字节，文件摘要与 POI 文本还原全部通过。 |
| 同步后的前端 | `npm --prefix web test` 6 项通过，`npm --prefix web run build` 成功。 |

CAP-01 使用高度重复的合成文本验证边界条件及完整性，归档大小和耗时仅是该样例的本机实测值。真实文书分布、同时在线人数与公共服务器容量仍需另行测量。

## 3. 接口集合的使用

1. 将 OpenAPI 或 Postman Collection 导入团队使用的接口平台。`baseUrl` 配置为测试后端，`teamId` 等标识替换为实际测试团体和文书修订。
2. 通过公共平台登录正式域，使用当前测试角色的会话 Cookie。管理员创建并启动任务，分别用两名独立标注员完成同一篇目的 CUT、ELEMENT 与 RELATION 流程。阶段通过后工作台返回的新 `phaseContext`、`draftRev` 用于后续请求。
3. 裁定员收齐后读取候选与 `sourceSetRev`，按实际候选快照构造完整 `sources`，保存裁定稿、处理争议并定稿。定稿的 `finalId` 可供管理员选择导出。
4. 下载归档后核验 SHA-256，使用合成 JSON 文件在另一可编辑指派中测试再导入。改派、交接、退回、取消为独立的分支场景，使用各自满足状态条件的记录。各请求的失败码与详细恢复规则见 [正式 API 契约](../api/formal.md)。

接口集合会从成功回执提取常用 ID 和版本变量。每次新变更自动生成请求号；需要验证原请求重放时，将集合的 `requestId` 设置为原值，并保持原参数不变。数值占位符、正文区间、稳定 ID 和草稿真实来源须根据当前测试记录调整。

## 4. 团队后续联调顺序

| 负责成员 | 需要交付的接口与联调场景 |
| --- | --- |
| 唐韵哲 | 实际会话、正式域角色鉴权、冻结文书修订、同数据源 REQUIRED 事务、团体权限共享/独占锁、操作审计、统一异常响应、ZIP 下载和 multipart 配置。先复用 DB-01、DB-03 的场景。 |
| 邵奕凝 | `FormalAnnotationAccess` 的真实校验、差异报告、切分与要素一致性指标、稳定关系端点、编译图与分组导出。替换测试规则后复现 DB-02、DB-04、DB-06。 |
| 郑淮霖 | 调用 `formal.openapi.json` 中的工作台、复核、候选、定稿和交换接口，按 `allowedActions`、阶段上下文及版本控制界面；完整验证真实浏览器中的 SVG/PNG/JPG 图示生成与组合 ZIP。 |
| 苏雨 | 接入上述公共服务、修复集成差异，复测权限注入、多人并发、冻结结果、长文书与多篇归档容量，并记录实测响应时间与内存占用。 |

### PR #4 平台接线

`codex/formal-platform-integration` 接入 PR #4 的 `4914dc5` 和正式模块的 `64e4a9f`。默认启动注册任务与成员交接接口，部署数据库需应用 `01-platform.sql`、`03-formal.sql`。任务使用正式域会话、团体有效角色和数据库中的文书修订元数据。可通过 `legal.formal.guide-versions` 配置指南版本，默认 `v1.2`。

平台变更持有同一个团体行的独占锁，先由真实守卫检查相应正式责任，再更新角色或成员状态并写成功审计。守卫要求加入已有事务，正式 Mapper 共享数据源和事务管理器。只有撤销标注员或裁定员角色会触发正式责任检查；有未交接责任返回 `409 INVALID_STATE`。

在仓库根目录执行联合验收：

```powershell
pwsh -File server/scripts/test-formal-integration.ps1 -PlatformOnly
```

脚本用隔离的 MySQL 实例创建两个测试库，分别运行平台现有测试和真实守卫集成测试。新用例覆盖撤销角色、管理员移除、本人退团、交接后放行、无业务角色成员退团、仅撤销管理员角色，以及提交先行和撤销先行的真实并发。提交测试从数据库读取合成正文并使用测试规则。

本机使用 MySQL 8.0.46 通过 21 项 Maven 测试，含平台原有 8 项 MySQL 场景和 4 项新增联合测试，无跳过。提交先行时，撤权等待事务提交后返回 `409 INVALID_STATE`；撤权先行时，等待中的正式提交重新校验权限后返回 `403 FORBIDDEN`。

部署工作台、裁定与交换接口时，提供真实 `FormalAnnotationAccess` 实现并启用 Spring profile `formal-annotation`。规则模块与正式前端接入后，再验收从两篇任务创建到定稿、图片组合归档和再导入的浏览器流程。
