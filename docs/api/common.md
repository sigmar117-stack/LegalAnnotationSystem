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
  - `DELETE /sessions/current` 按路径指定的系统域退出，删除匹配的服务端会话并清除该域 Cookie。退出返回 204，其他域会话继续有效。
  - 仅正式标注支持 `POST /api/formal/registrations`：提交 `{name, email, unit}`，写待审核申请并返回受理编号，不建立可登录账号。
- 登录/恢复响应示例：

```json
{
  "ok": true,
  "data": {
    "accountId": "u1",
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
- 正式任务通过 `DocumentService.lockFormalRevision` 在事务内读取并锁定本团修订引用。工作台、裁定与导出通过文书服务读取本团已确认的冻结正文，教学侧继续按班级读取修订。
- `reason_start`/`reason_end` 与工作台编辑区间一致，为全文 UTF-16 码元下标、左闭右开；交换文件和导出使用 Unicode 码点，由交换模块换算并验证扩展汉字往返。
- 正文或理由范围变化时新增 `document_revision` 行（新 `revisionId`），旧修订继续供在途任务和已发布练习读取；冻结后不得修改正文空白。
- 已被任务、标注或已发布练习引用的文书只能归档（`status='ARCHIVED'`），未引用文书才可删除；归档不影响已引用修订的读取。
- 正式域文书写入先取得团体共享锁，再检查管理员角色并锁定原文书。修订和移除在 `READ COMMITTED` 事务内读取加锁后的最新版本与引用，避免并发修订写入重号，或删除刚被任务引用的正文。
- 权限：正式侧仅本团管理人员写；教学侧仅本班教师写、学生读取本班材料（班级身份由教学模块提供校验方法）。
- 导入支持粘贴文本、UTF-8/GBK TXT、含文本层 PDF 与 DOCX，单件不超过 50 MB。扫描件可先提取文本再粘贴。

以下路径相对 /api/formal/teams/{teamId} 或 /api/teaching/classes/{classId}。

1. POST /previews 接受 JSON 字段 text 或 multipart 字段 file。预览包含 previewId、text、title、reasonStart、reasonEnd、meta。可手动校正理由边界。
2. POST /documents 发送预览结果及 kind，全文与预览一致时创建首个修订。GET /documents 返回活动文书列表。GET /documents/{id} 读取当前详情和 revisionId。
3. PUT /documents/{id} 带上本次打开时的 revisionId、全文、标题、类型、理由范围及元信息。其他人已经修订时返回 409。DELETE /documents/{id} 根据引用状态返回 ARCHIVED 或 DELETED。
4. GET /guides/v1.2 返回要素及关系标签。标注员在任务工作台按任务冻结的指南标注。

## 6. 时间、编码与数据库

- 数据库表 `DATETIME(6)` 统一保存 UTC；JDBC 连接设置 `connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true`。HTTP 时间使用带时区的 ISO 8601 字符串（如 `2026-10-20T10:00:00+08:00` 或 `...Z`），服务端按时间点比较。
- 业务截止时间使用北京时间并精确到秒；只有日期时取当日 23:59:59；仅当系统接收时刻严格早于截止才接受正式提交。
- 文本统一 UTF-8（`utf8mb4`、`utf8mb4_bin`）；上传文件单件上限 50 MB，multipart 已配置。
- 在 `server/sql/` 下依次执行 `01-platform.sql`、`02-annotation.sql`、`03-formal.sql` 和 `04-teaching.sql`。已有联调库的补建步骤见 [README](../../README.md#1-创建空库)。

## 7. 账号与团体接口

### 7.1 会话与注册申请

| 方法与路径 | 请求 | 成功返回 | 说明 |
| --- | --- | --- | --- |
| `POST /api/formal/sessions`、`POST /api/teaching/sessions` | `{email, password}` | `{accountId, name, organizations:[{id,name,roles}]}` | 200；写入对应 `formal_session`/`teaching_session` Cookie。凭据错误 401 `UNAUTHENTICATED`，锁定期间提示稍后再试 |
| `GET /api/formal/sessions/current`、`GET /api/teaching/sessions/current` | 无 | 同登录返回 | 未登录或会话失效 401 |
| `DELETE /api/formal/sessions/current`、`DELETE /api/teaching/sessions/current` | 无 | 204 | 删除服务端会话并清除 Cookie，原 Cookie 立即 401 |
| `POST /api/formal/registrations` | `{name, email, unit}` | `{receiptNo, status:"PENDING"}` | 201；校验完整性、邮箱格式与重复申请（待审/已有账号均 409 `INVALID_STATE`）；被拒后可重新申请 |

- 邮箱统一去空白并转小写；密码至少 8 位，使用 BCrypt 保存。
- 连续失败 5 次锁定 15 分钟；失败计数在独立事务中提交，不会因 401 回滚；登录成功或锁定到期后清零。
- 会话令牌 32 字节随机数，Cookie `HttpOnly; SameSite=Lax; Path=/api/{system}; Max-Age=604800`，数据库只存 SHA-256。
- `organizations` 来自按系统域注册的 `OrganizationDirectory` Bean：正式域由 `TeamOrganizationDirectory` 查询活动团体；教学域由 ClassDirectory 查询本人加入的班级。
- 返回的角色名：正式域 `最高管理`（`team.owner_id`）、`管理员`（`ADMIN`）、`标注员`（`ANNOTATOR`）、`裁定员`（`CURATOR`）；同一用户可拥有多个身份（例如 `最高管理` + `标注员`）。教学域为 `老师`、`学生`。

登录成功示例：

```http
POST /api/formal/sessions
Content-Type: application/json

{"email":"admin@test.local","password":"..."}
```

```http
HTTP/1.1 200
Set-Cookie: formal_session=...; Path=/api/formal; Max-Age=604800; HttpOnly; SameSite=Lax

{"ok":true,"data":{"accountId":"u-admin","name":"甲团管理员","organizations":[
  {"id":"team-a","name":"甲团","roles":["最高管理"]},
  {"id":"team-b","name":"乙团","roles":["标注员"]}
]}}
```

### 7.2 团体、成员与身份（均要求正式域会话 Cookie）

| 方法与路径 | 请求 | 成功返回 | 权限与规则 |
| --- | --- | --- | --- |
| `GET /api/formal/teams` | 无 | `organizations` 列表 | 本人所在活动团体 |
| `POST /api/formal/teams` | `{name}` | 201 `{id, name, ownerId, inviteCode, roles}` | 任意正式用户；创建者为最高管理 |
| `POST /api/formal/teams/lookup` | `{inviteCode}` | `{teamId, teamName, state}`，state 为 `NONE`/`PENDING`/`MEMBER` | 身份码无效或已重置 422 |
| `POST /api/formal/teams/join-requests` | `{inviteCode, note?}` | 201 `{requestId, teamId, teamName, status:"PENDING"}` | 已是成员或已有待审申请 409 `INVALID_STATE`（附带 state） |
| `GET /api/formal/teams/{teamId}` | 无 | `{id, name, ownerId, ownerName, roles, inviteCode}` | 活动成员可读；`inviteCode` 仅管理员/最高管理可见 |
| `GET /api/formal/teams/{teamId}/members` | 无 | `[{accountId, name, email, owner, roles, joinedAt}]` | 管理员/最高管理 |
| `GET /api/formal/teams/{teamId}/join-requests?status=PENDING` | 无 | `[{id, accountId, accountName, accountEmail, note, status, createdAt, reviewedAt}]` | 管理员/最高管理 |
| `POST /api/formal/teams/{teamId}/join-requests/{requestId}/decision` | `{approve: true/false}` | 更新后的申请 | 管理员/最高管理；通过只建立成员关系，不自动授予业务身份；已处理 409 附带 status |
| `PATCH /api/formal/teams/{teamId}/members/{accountId}/roles` | `{roles:["ADMIN","ANNOTATOR","CURATOR"]}` | `{accountId, roles}` | 提交完整的目标身份集合；规则见 7.3 |
| `DELETE /api/formal/teams/{teamId}/members/{accountId}` | 无 | `{accountId, removed:true}` | 管理员/最高管理可移除；本人可退团；最高管理不可移除（须先转交）；普通管理员不可移除管理员 |
| `POST /api/formal/teams/{teamId}/invite-code/reset` | 无 | `{inviteCode}` | 仅最高管理（L06）；旧码立即失效，已有成员与已提交申请不受影响 |
| `POST /api/formal/teams/{teamId}/transfer-owner` | `{newOwnerId}` | `{id, ownerId, ownerName}` | 仅最高管理；接收者须为活动成员且非本人；原最高管理保留既有身份记录 |
| `POST /api/formal/teams/{teamId}/dissolve` | 无 | `{id, status:"DISSOLVED"}` | 仅最高管理；只改状态保留历史与审计，重复调用返回当前状态 |

- 所有修改操作在 `READ COMMITTED` 事务中先对 `team` 行加 `FOR UPDATE`，再校验身份与写入；存在未交接的正式标注/裁定责任时，移除成员或撤销身份前调用 `MemberHandoffGuard`，由正式服务检查未交接的任务，返回 `409 INVALID_STATE`。
- `TeamService` 通过 `TeamAccess.lockMembershipScope(teamId, shared)` 提供团体行锁，使用 `REQUIRED` 传播，供正式模块在自己的事务中调用。
- 每个成功变更与 `audit_log` 写入同一事务；操作包括 `TEAM_CREATED`、`JOIN_REQUESTED`、`JOIN_APPROVED`、`JOIN_REJECTED`、`ROLES_UPDATED`、`MEMBER_REMOVED`、`MEMBER_LEFT`、`INVITE_CODE_RESET`、`OWNER_TRANSFERRED`、`TEAM_DISSOLVED`。

### 7.3 身份变更边界

| 操作者 | 可调整对象 | 可授予/撤销 |
| --- | --- | --- |
| 最高管理（`owner_id`） | 任意活动成员（含本人） | `ADMIN`、`ANNOTATOR`、`CURATOR`；最高管理本身隐式拥有管理员权限 |
| 普通管理员（`ADMIN`） | 非管理员、非最高管理成员；本人可兼任标注员/裁定员 | `ANNOTATOR`、`CURATOR`；不能改变 `ADMIN` 身份，不能修改其他管理员或最高管理 |
| 其他成员 | 本人（退团） | 无 |

### 7.4 管理命令行（维护方开通账号 / 测试库初始化）

主类检测到 `--legal.admin.command=` 时不启动 Web 容器，执行后退出，可重复执行。需要与 README 相同的数据库环境变量。

```bat
java -jar server\target\legal-annotation-server-0.1.0-SNAPSHOT.jar ^
  --legal.admin.command=approve-registration --legal.admin.receipt=REG-XXXXXXXX --legal.admin.password=初始密码
```

| command | 参数 | 作用 |
| --- | --- | --- |
| `approve-registration` | `--legal.admin.receipt`、`--legal.admin.password` | 审核通过正式注册申请并开通 `ACTIVE` 账号 |
| `reject-registration` | `--legal.admin.receipt`、`--legal.admin.reason` | 驳回申请并记录原因 |
| `create-account` | `--legal.admin.domain=FORMAL\|TEACHING`、`--legal.admin.email`、`--legal.admin.name`、`--legal.admin.unit`（可选）、`--legal.admin.password` | 直接建立账号（教学账号按课程名单准备） |
| `reset-password` | `--legal.admin.domain`、`--legal.admin.email`、`--legal.admin.password` | 重置密码并解除锁定 |
| `seed-test-identities` | `--legal.admin.password` | **仅测试库**：建立下列固定测试身份（口令为传入的测试口令） |

测试身份（`seed-test-identities`，可重复执行）：

| 账号 | 邮箱 | 身份 |
| --- | --- | --- |
| `u-admin` | `admin@test.local` | 甲团（`team-a`）最高管理；乙团（`team-b`）标注员 |
| `u-ann1` | `ann1@test.local` | 甲团标注员 |
| `u-ann2` | `ann2@test.local` | 甲团标注员 |
| `u-cur1` | `cur1@test.local` | 甲团裁定员 |
| `u-owner-b` | `owner-b@test.local` | 乙团最高管理 |
| `t-teacher` | `teacher@test.local` | 教学账号（老师） |
| `s-stu1`、`s-stu2` | `stu1@test.local`、`stu2@test.local` | 教学账号（学生） |

测试团体身份码：甲团 `ALPHA-1001`，乙团 `BRAVO-2002`。

### 7.5 测试

真实账号测试需设置 LEGAL_TEST_DB_URL，并使用单独建好的可清空库。具体命令和浏览器验收步骤见[启动说明](../../README.md)。
