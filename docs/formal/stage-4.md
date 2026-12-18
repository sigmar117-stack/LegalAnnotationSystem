# 阶段4 成果导出与再导入

## 功能

- 管理员选取已进入 OUTPUT 的任务定稿，冻结文书 ID、正文修订、指南、标注快照、来源、争议、确认人以及已定稿图与布局。
- 后端生成多篇数据 ZIP，包括 UTF-8 JSON、BOM CSV、XLSX（documents、elements、relation-members）。按定稿号区分文件，保存生成记录、归档和 SHA-256。
- SVG / PNG / JPG 由 web 使用同一份清单及 graph-input.json 渲染。清单固定文件名、定稿版本及图示输入 SHA-256，提供组合包合成与版本校验依据。
- 支持导出记录分页查询、失败后沿用原请求重试、待生成或失败记录取消、下载时重新验证团体管理员权限。归档状态和文件在同一事务保存。
- 再导入校验 UTF-8 JSON、schema、正文 ID、修订与指南、Unicode 码点位置、要素类型、引用及分组。导入由正式工作台事务处理，保留期限、访问权限、expectedRev、phaseContext、requestId 的一致性。冻结要素沿用已批准的稳定 ID，其他导入条目重新生成 ID 并替换嵌套引用。

## 代码与存储

阶段4分支 feat/formal-export 继承 feat/formal-review。交换服务、格式转换、归档、HTTP 和持久化位于 `server/src/main/java/cn/edu/nju/legal/exchange/`。formal_export 表保存请求号及固定输入、状态、校验值和 LONGBLOB 归档；初始化与生成各使用独立事务，生成失败后同一请求可重试。定稿查找通过团体作用域的 Mapper 查询；导入复用 FormalWorkspaceService 的正常草稿事务。

UTF-8 JSON 通过专用 Jackson codec 采用 snake_case；CSV、XLSX 和 ZIP 使用 JDK，无新增第三方依赖。具体接口、图示合成方式、出入参见 [正式 API 第5节](../api/formal.md) 与 [交换样例](../examples/formal/exchange-v1.json)。交换 schema 版本为 1.0，与标注指南版本 v1.2 独立。

## 模块对接

| 负责人模块 | 本阶段所需协作 |
| --- | --- |
| 唐韵哲 / platform | FormalPlatformAccess.Revision 提供实际 documentId、title、revisionId；访问校验、可读取冻结正文修订、同事务审计。配置 ExchangeMapper、MyBatisExchangeStore、ExchangeService、JacksonExchangeJson、multipart、ZIP 字节响应转换器、SQL 与数据库归档容量；异常契约沿用 formal API。 |
| 邵奕凝 / annotation | 提供 FormalAnnotationAccess.exchangeGroups，从已冻结图及快照映射稳定的 group id/kind/members；由已有 validate(true)、compile 完成整个导入文件验证。确认交换字段、类型子类和分组口径。 |
| 郑淮霖 / web | 按 finalIds、formats、requestId 创建导出，读取状态、下载 ZIP 并校验 archiveSha256；按 manifest 的 webFiles/graphInputSha256 渲染三种图片并组合。导入表单携带当前工作台 phaseContext、draftRev 和 JSON 文件，按 importReport 刷新当前阶段。 |

## 验证

JDK 17，运行 `powershell -File server/scripts/test-formal-stage1.ps1 -DependencyClasspath <Spring、MyBatis、Jackson及测试依赖路径>`。阶段1至3回归与阶段4真实 Jackson、ZIP、CSV BOM、XLSX 三工作表 XML、MyBatis 映射及 Spring MVC 接口检查。使用合成数据验证跨团体下载和角色撤销、定稿未全部完成拒绝导出、两篇固定导出、异常重试和取消、并发请求重放、归档与清单校验、嵌套关系和非 BMP 字符码点往返、非法文件拒绝及导入后正常提交。

公共 Spring Boot 工程和实际标注规则尚未合入 main，本阶段业务测试使用内存事务及标注规则替身。真实 MySQL 多连接、规则与分组算法、前端 SVG/PNG/JPG 渲染和组合包跨设备联调仍需在公共工程合入后执行。
