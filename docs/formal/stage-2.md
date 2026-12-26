# 阶段2 正式标注提交

## 已实现

- 正式工作台查询、草稿修订号、阶段令牌和个人编辑权限。
- CUT 独立分步稿、颗粒度复核、退回新轮、统一切分；ELEMENT 独立分步稿、要素复核、统一要素版本；RELATION 独立关系标注。
- 复核修复后同一轮全部独立稿收齐前只能查询进度；退回理由持续展示到该阶段通过，并提供只读复核轮次历史。
- 由规则接口执行分步和完整标注校验、一致性指标及正式图结构编译。冻结同一份正式稿、图、布局、提交时间和首次任务阶段。
- 正式提交、更新个人 SUBMITTED、递增 sourceSetRev、任务级收齐推进 REVIEWING、审计及请求回执处于同一事务。
- 同一请求成功重放、异参冲突、重复正式提交拒绝；按指派、篇目、任务期限优先级校验；失效指派无法继续访问工作台。

## 代码与存储

基于阶段1分支 feat/formal-tasks 建立 feat/formal-submit。六个 HTTP 入口见 [正式 API](../api/formal.md)。正式模块的五张新表位于 `server/sql/03-formal.sql`，数据访问由 FormalWorkspaceMapper 和 MyBatisFormalWorkspaceStore 实现。草稿、复核轮、分步稿、正式稿及操作回执以 JSON 冻结，另设索引字段和唯一约束。已通过的复核轮 ID 即统一版本号，正式稿通过 elementRev 引用已通过的要素轮。历史分步记录保留供后续审查。

## 联调依赖

| 模块 | 所需接口 |
| --- | --- |
| platform | 会话 actor、团体角色、冻结正文修订、指南、同事务的审计；正式任务与工作台 MyBatis mapper 必须使用同一事务及数据库连接（READ COMMITTED） |
| annotation | 按正文和指南执行不完整草稿及完整阶段校验；返回 CUT 颗粒度差异及 ELEMENT 一致性指标与算法版本；由同一冻结快照构造可追溯的论证图 |
| web | 读取工作台 phaseContext、draftRev、allowedActions、returnReason；保存时携带 phaseContext；分步复核使用 roundNo、phaseSourceRev；正式提交沿用成功请求号重放 |

公共 Spring 配置、统一异常处理（包括 FormalProblem 的 issues/currentRev）、JSON codec 以及实际 MySQL 事务测试待公共工程提供后完成。当前规则替身只用于测试服务协调行为。CUT ≤10% 和 ELEMENT >80% 的阶段适用口径、scopeId 的使用及快照子结构随联调确认。

## 本地验证

JDK 17 下运行 `powershell -File server/scripts/test-formal-stage1.ps1`，包含阶段1回归和阶段2业务测试。当公共依赖可用时，传入 `-DependencyClasspath` 检查 Spring MVC 接口、MyBatis 映射及 Jackson 序列化。测试覆盖分步退回、边界阈值、旧修订、阶段令牌、跨身份访问、截止、改派、正式提交回执、审计失败回滚、两篇任务全量收齐和并发收稿。内存事务验证不能替代真实数据库多连接测试。
