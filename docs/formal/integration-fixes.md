# 阶段0—4复核修复与联调接线

基线 feat/formal-export（809bc15），修复分支 fix/formal-integration。保留阶段0至4的分支及历史，修复集中在本模块，复核以 V2.4 正式收稿流程和指定 v1.2 标注指南为依据。

## R01—R06 修复

| 编号 | 实现及验收 |
| --- | --- |
| R01 定稿发现及查看 | GET G/finals 和 GET G/finals/{finalId} 返回授权清单、冻结正文、快照、图和布局；管理员仅 OUTPUT 可选择导出，任务裁定员及有效指派标注员可读获授权的定稿。标注员、管理员仍受裁定工作台权限约束，跨团与其他篇目拒绝。 |
| R02 独立性 | 分步复核在当前轮收齐前仅返回 submittedCount、轮次信息及 ready=false；candidates=[]、metric=null。兼任该篇标注员的裁定员同样遵守该规则。收齐后才开放阶段稿。 |
| R03 裁定责任交接 | GET G/members/{id}/formal-handoff 同时返回标注指派和任务裁定责任；PATCH G/tasks/{id}/curators 将原裁定员任务授权与全部未定稿篇目责任转交有效新裁定员，记录原因、操作者、受影响篇目及时间。定稿保持冻结。成员/角色移除前的事务守卫见下文。 |
| R04 退回意见 | 新一轮开始和其他人先提交后，个人工作台仍返回当前阶段上一有效退回理由，阶段通过后清除；新增 phase-review/history 只读轮次历史。 |
| R05 幂等性 | 布局的 JSON 标量类型进入新摘要，区分数值、字符串、布尔及 null；无布局及空布局旧摘要兼容，已有统一区间上下文令牌保持。旧非空布局回执按当前个人草稿或历史裁定稿核对后重放；旧个人草稿已覆盖而无法核对时返回 REQUEST_CONFLICT。 |
| R06 争议闭环 | 按指南一般性分歧须记录理由并协商解决的要求，普通与核心 OPEN 争议均禁止定稿；只有全部解决才提供 FINALIZE。旧冻结定稿仍保留原版本。 |

复核报告其他独立修复：

- 跨账号改派允许指定 add[].replacesAssignmentId，须明确指向本次移除的原指派并保持唯一替换；历史稿及原指派保留。
- 待办只提供打开工作台的 VIEW，精准编辑、分步提交和正式提交权限由实时工作台返回，避免待复核时显示可编辑操作。
- 新增裁定稿历史、正式提交历史（含失效标记）和分步轮次历史的只读查询，当前候选仍只包含有效稿。
- 导出记录状态筛选和分页由数据库执行；每页返回原有响应字段。任务列表实际并发一致性、导出摘要投影及大包性能在真实 MySQL 环境测量后处理。
- 同步逻辑模型与物理 SQL（16张表）、全部29个 HTTP 路径、合成样例与既有回归说明。

接口完整出入参见 [正式API](../api/formal.md)，新增业务端点均通过独立 HTTP 实测。

## 团队交接

### 唐韵哲 / platform

- 实现 FormalPlatformAccess.lockMembershipScope(teamId, MembershipLock.SHARED/EXCLUSIVE)，在相同 DataSource 上锁团体稳定记录。所有正式业务先取共享锁、校验角色，再取得任务锁；所有身份授予/撤销、离团/成员移除，先取独占锁，再完成检查与操作。建议 MySQL 8 使用 FOR SHARE / FOR UPDATE，正式业务 READ COMMITTED。支持来自平台事务的 REQUIRED 传播，锁保持至最外层提交。
- 实际成员/身份撤销事务调用 FormalTaskService.requireMemberHandoffComplete(teamId,actorId,memberId,removedRoles)。管理员或当前成员本人可执行交接检查，成员操作授权仍归平台；传递真正将被移除的角色集合。全团移除传全部角色，存在未交接的对应职责则 INVALID_STATE。查询前端可用成员 formal-handoff 接口，完成交接后旧权限失效。
- 注册 FormalTaskMapper、FormalWorkspaceMapper、FormalReviewMapper、ExchangeMapper 四套映射，避免把业务接口当作 Mapper 扫描；按顺序执行 01、02、03、04 SQL，03 新增 formal_curator_handoff 表（CREATE IF NOT EXISTS），现有历史表无需覆盖。保留原始成员 ID 与历史引用。
- 实际 Spring Bean、会话身份、冻结文书（Revision.documentId、正文和说理范围）、审计、异常（currentRev/sourceSetRev/issues）、UTC/Jackson 映射和 ZIP/multipart 配置仍待公共工程接线。

### 郑淮霖 / web

- 定稿列表先 GET G/finals；管理员按 exportable 选定稿，使用 finalId 调详情或 POST G/exports。详情只读，仅提供冻结成果。列表 VIEW 用于打开工作台，保存和提交权限以实时工作台 allowedActions 为准。
- 成员交接页面先 GET G/members/{id}/formal-handoff，按任务选替代裁定员及理由，PATCH G/tasks/{id}/curators 后刷新责任、工作台和候选。
- 分步复核未收齐时使用 submittedCount 和 round.participants 人数展示进度，收齐后方显示候选；退回理由持续展示，history 接口只读。
- 裁定页面显示普通/核心争议 OPEN 状态，全部解决后才能确认；使用新增历史接口追溯，当前候选不包含无效历史稿。保留版本冲突的当前修订号、源版本及问题详情。
- 导出历史仍按 status/page/size 查询，图示与组合 ZIP 沿用阶段4固定 graph-input 和 SHA-256 契约；再导入携带正确 phaseContext 和 expectedRev。

### 邵奕凝 / annotation

共享规则边界不变：validate、compare、differences、compile、exchangeGroups 必须接入真实 v1.2 指南实现。确认 CUT ≤10% 与 ELEMENT >80% 的指标阶段及多人公式；专家疑难问题说明和定期一致性监测的共享数据接口仍需协作。正式全过程依 V2.4 全任务收齐后开启裁定。scopeId 个人稿为 assignmentId、统一稿为 taskItemId，待共用字段样例对齐。

## 本轮验证与剩余联调

JDK 17 独立运行 server/scripts/test-formal-stage1.ps1，提供 -DependencyClasspath 后运行完整 Spring MVC/MyBatis/Jackson 检查。阶段1至4原回归、FormalIntegrationServiceTest、FormalIntegrationHttpCheck 均通过。新场景覆盖兼任角色及跨团隐藏、退回新轮、数字与字符串冲突、旧回执安全兼容、普通争议阻止定稿、管理员发现与查看定稿、裁定员接任/审计失败回滚/重放、旧角色失权、跨人替换、历史稿及逐篇定稿。真实数据库未执行，Mapper XML 以实际 MyBatis 解析及绑定 SQL 检查。

联合验收依序：公共工程及事务锁接线 → 真实 annotation 规则 → 两篇任务真实 HTTP 从创建至收齐 → 候选及责任交接、历史、定稿 → 导出清单、三类图片组合 ZIP 与再导入 → 真实多连接（成员移除与提交并发、交接与定稿并发）、UTC 截止、Excel/容量/多设备验证。公共模块尚需交付，实际 MySQL 和浏览器联调仍待执行。
