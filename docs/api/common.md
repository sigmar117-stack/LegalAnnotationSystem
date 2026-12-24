# 公共接口与平台约定

本文件由后端基础、账号与文书模块（唐韵哲）维护。正式标注（`docs/api/formal.md`）、标注规则（`docs/api/annotation.md`）、教学（`docs/api/teaching.md`）均以本文件为公共约定；字段调整须在 PR 中列出受影响的调用方。

## 1. 路径与响应约定

- 标注系统前缀 `/api/formal`，教学系统前缀 `/api/teaching`；组织级接口简写：
  - `G` = `/api/formal/teams/{teamId}`
  - `C` = `/api/teaching/classes/{classId}`
- JSON 字段统一 camelCase；ID 为不透明字符串（不超过 128 字符）。
- 成功：`{"ok":true,"data":{...}}`。新增资源返回 201，查询、更新或成功重放返回 200，退出登录返回 204。
- 失败：`{"ok":false,"code":"...","message":"...","currentRev":8,"sourceSetRev":3,"issues":[...]}`，`currentRev`/`sourceSetRev`/`issues` 等字段按需附带。

| HTTP | code | 含义 |
| --- | --- | --- |
| 401 | `UNAUTHENTICATED` | 未登录或会话失效，客户端重新登录 |
| 403 | `FORBIDDEN` | 无权限或对象不属于当前组织，不返回其他组织内容 |
| 404 | `NOT_FOUND` | 资源不存在或已不可见 |
| 409 | `DRAFT_CHANGED` / `VERSION_CONFLICT` / `SOURCE_CHANGED` / `INVALID_STATE` / `REQUEST_CONFLICT` / `ALREADY_SUBMITTED` | 版本、状态或幂等冲突，客户端按码恢复 |
| 422 | `INVALID_ARGUMENT` / `EXPIRED` | 输入不合法或已过截止 |
| 500 | `INTERNAL_ERROR` / `SAVE_FAILED` | 服务端失败，保留输入后重试 |

- 写接口使用 `requestId` 实现重放幂等：同一操作重发沿用原请求号并返回原回执；新操作换新号。

## 2. 会话与账号边界

- 两套账号、两套会话严格分开：`account.domain` 为 `FORMAL` 或 `TEACHING`，唯一键 `(domain, email)`，同一邮箱在两个系统互不影响。
- 会话 Cookie 按系统域分开，均为 `HttpOnly`、`SameSite=Lax`：
  - 标注系统：`formal_session`
  - 教学系统：`teaching_session`
- 会话接口（前置分别为 `/api/formal`、`/api/teaching`）：
  - `POST /sessions`：提交 `{email, password}`，成功返回当前用户与所属组织。
  - `GET /sessions/current`：刷新后恢复当前用户；未登录或会话失效返回 401。
  - `DELETE /sessions/current`：退出并删除服务端会话；成功返回 204，原会话立即失效。
  - 仅正式标注支持 `POST /api/formal/registrations`：提交 `{name, email, unit}`，写待审核申请并返回受理编号，不建立可登录账号。
- 登录/恢复响应示例：

```json
{
  "ok": true,
  "data": {
    "name": "甲",
    "organizations": [
      { "id": "G1", "name": "一组", "roles": ["管理员"] }
    ]
  }
}
```

- `roles` 为当前组织内的中文身份名：标注系统 `最高管理`（团体创建者）、`管理员`、`标注员`、`裁定员`；教学系统 `老师`、`学生`。账号本身不含任何业务权限。
- 密码使用专用哈希保存（BCrypt），不保存或记录明文；连续失败 5 次锁定 15 分钟；会话令牌只保存 SHA-256。
- 当前操作者（actorId）只能从服务端会话取得，不从请求体或 URL 参数指定；跨组织的 `teamId`/`classId` 必须按成员关系重新校验。

## 3. 权限、组织与数据隔离

- 团体角色存于 `team_member_role`：`ADMIN`（管理员）、`ANNOTATOR`（标注员）、`CURATOR`（裁定员）；`team.owner_id` 为唯一最高管理，并视为拥有 `ADMIN` 权限。
- 仅有成员关系而没有 `ANNOTATOR`/`CURATOR` 行的成员不能进入标注区或裁定区，管理员同样需要被授予对应身份。
- 普通管理员不能修改其他管理员；最高管理可任命/移除管理员、转交最高管理、解散团体。
- 团体之间、班级之间数据不可见；跨组织访问返回 403 且不泄露对象内容。
- 操作审计写入 `audit_log`：操作者、组织、对象、动作、时间、结果；成功事件与业务更新处于同一事务，不记录口令、完整作答或全文。

## 4. 团体权限锁与成员交接（供正式标注模块）

- `FormalPlatformAccess.lockMembershipScope(teamId, SHARED/EXCLUSIVE)` 的实现使用与正式业务相同的 `DataSource`、`REQUIRED` 事务传播、`READ COMMITTED` 隔离级别，对 `team` 行加锁：`SHARED` 用 `SELECT ... FOR SHARE`，`EXCLUSIVE` 用 `SELECT ... FOR UPDATE`；锁保持至最外层事务提交。
- 统一加锁顺序：正式业务先取团体共享锁、校验角色，再取任务锁；平台授予/撤销身份、离团、移除成员先取团体独占锁，再检查交接并写入。
- 成员移除、离团或撤销身份时，平台在同一 `REQUIRED` 事务中调用 `FormalTaskService.requireMemberHandoffComplete(teamId, actorId, memberId, removedRoles)`，传递实际被移除的角色集合；存在未交接的正式标注指派或裁定责任时返回 `409 INVALID_STATE`。管理员或当前成员本人可执行自己的交接检查，实际成员操作授权仍由平台判断。

## 5. 文书与正文修订

- 存储表：`document`（归属 `org_type` = `TEAM`/`CLASS` + `org_id`、标题、案例类型 `case_kind`、元信息 `meta` JSON、状态 `ACTIVE`/`ARCHIVED`）与 `document_revision`（不可变正文、理由范围、`revision_no`、`confirmed`）。
- 读取冻结正文：按 `revisionId` 取 `document_revision` 与所属 `document`，得到标题、`documentId`、正文 `text`、理由范围 `reason_start`/`reason_end`、`confirmed` 与归档状态。
- `reason_start`/`reason_end` 与工作台编辑区间一致，为全文 UTF-16 码元下标、左闭右开；交换文件和导出使用 Unicode 码点，由交换模块换算并验证扩展汉字往返。
- 正文或理由范围变化时新增 `document_revision` 行（新 `revisionId`），旧修订继续供在途任务和已发布练习读取；冻结后不得修改正文空白。
- 已被任务、标注或已发布练习引用的文书只能归档（`status='ARCHIVED'`），未引用文书才可删除；归档不影响已引用修订的读取。
- 权限：正式侧仅本团管理人员写；教学侧仅本班教师写、学生读取本班材料（班级身份由教学模块提供校验方法）。
- 导入支持粘贴文本、UTF-8/GBK TXT，后续接入含文本层 PDF 与 DOCX；单件不超过 50 MB；解析失败明确指出文件名，不使用内置样例替代。

## 6. 时间、编码与数据库

- 数据库表 `DATETIME(6)` 统一保存 UTC；JDBC 连接设置 `connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true`。HTTP 时间使用带时区的 ISO 8601 字符串（如 `2026-10-20T10:00:00+08:00` 或 `...Z`），服务端按时间点比较。
- 业务截止时间使用北京时间并精确到秒；只有日期时取当日 23:59:59；仅当系统接收时刻严格早于截止才接受正式提交。
- 文本统一 UTF-8（`utf8mb4`、`utf8mb4_bin`）；上传文件单件上限 50 MB，multipart 已配置。
- 建库执行顺序：`server/sql/01-platform.sql` → `02-annotation.sql` → `03-formal.sql` → `04-teaching.sql`；`01` 不引用后续脚本创建的表。

## 7. 接口落地进度

| 范围 | 接口 | 状态 |
| --- | --- | --- |
| 公共 | `GET /api/health` | 已实现（`chore/server-bootstrap`） |
| 账号 | `POST/GET/DELETE .../sessions`、`POST /api/formal/registrations` | 待 `feat/auth-teams` |
| 团体 | 创建/申请加入/审核/切换/成员身份/身份码/转交/解散 | 待 `feat/auth-teams` |
| 文书 | 预览、导入、列表、详情、修订、元信息更新、归档、删除 | 待 `feat/document-import` |

接口的完整请求与返回样例在对应 PR 合入时补充到本文件。
