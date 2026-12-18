# 正式标注 API 契约

当前为阶段0接口草案。路径以正式分工共同约定为基础，字段和状态语义用于前后端联调。正式实现应跟随 `docs/api/common.md` 与 `docs/api/annotation.md` 的公共约定，变更在对应 PR 中同步给调用方。

## 1. 请求与返回约定

公共前缀 G = `/api/formal/teams/{teamId}`。所有资源 ID 使用不透明字符串，JSON 字段统一 camelCase；导出交换文件采用固定 snake_case 字段。登录会话提供 actorId 和系统域，组织关系、指派资格和操作权限由后端查询。`deadline`、`submittedAt` 等采用带时区的 ISO 8601 时间，服务端按时间点比较。

成功返回 `{"ok":true,"data":{...}}`。201 表示新增资源，200 表示查询、更新或重放已成功的变更。失败按以下结构返回，允许额外提供 currentRev、sourceSetRev、issues 等用于恢复的字段。

```json
{"ok":false,"code":"DRAFT_CHANGED","currentRev":8,"message":"草稿已更新，请比对后保存"}
```

| HTTP | 业务码 | 调用方处理 |
| --- | --- | --- |
| 401 | UNAUTHENTICATED | 重新登录 |
| 403 | FORBIDDEN | 拒绝当前操作，无其他组织内容 |
| 404 | NOT_FOUND | 刷新当前授权列表 |
| 409 | DRAFT_CHANGED | 获取新稿，保留未保存输入；提交场景对应 V2.4 的 STALE_DRAFT |
| 409 | VERSION_CONFLICT | 重新获取冻结版本与校验结果 |
| 409 | SOURCE_CHANGED | 重新加载候选，核对裁定来源 |
| 409 | INVALID_STATE | 刷新阶段；V2.4 状态冲突映射为此码 |
| 409 | REQUEST_CONFLICT / ALREADY_SUBMITTED | 核对原成功请求或正式提交记录 |
| 422 | EXPIRED / INVALID_ARGUMENT | 提示已到期或具体错误位置 |
| 500 | SAVE_FAILED | 保留输入；按同请求号查询或重试，确认实际执行结果 |

修改已有草稿发送 expectedRev，正式提交使用 draftRev，定稿使用 reviewRev 及 sourceSetRev。变更接口发送 requestId，重复的同一操作请求应沿用原 requestId，新增操作使用新号。请求重放仍须满足读取原回执的访问授权。

## 2. 任务与指派（阶段1）

| 方法与路径 | 请求主要字段 | 成功返回 | 权限 |
| --- | --- | --- | --- |
| `POST G/tasks` | name、guideVersion、deadline、defaultCuratorId、curatorIds、items、requestId | taskId、stage、items | 本团管理员 |
| `POST G/tasks/{id}/start` | requestId | taskId、stage、items | 本团管理员 |
| `GET G/tasks` | 可选 stage，page 从 1 开始，size 默认 50、最多 200 | tasks、total | 本团有权用户，按身份裁剪 |
| `GET G/assignments` | 可选 progress，page 从 1 开始，size 默认 50、最多 200 | assignments、total | 标注员，仅本人 |
| `PATCH G/task-items/{id}/assignments` | add、removeAssignmentIds、deadlineUpdates、requestId | item、assignments、stage、sourceSetRev | 本团管理员且篇目未定稿 |

创建正式任务请求样例（测试身份见 [验收场景](../examples/formal/scenarios.json)）。

```json
{
  "name":"双篇独立标注",
  "guideVersion":"v1.2",
  "deadline":"2026-10-20T10:00:00+08:00",
  "defaultCuratorId":"CUR1",
  "curatorIds":["CUR1"],
  "items":[
    {"revisionId":"D1V1","annotatorIds":["U1","U2"]},
    {"revisionId":"D2V1","annotatorIds":["U1","U3"],"finalCuratorId":"CUR1"}
  ],
  "requestId":"create-1"
}
```

创建保存 DRAFT。返回任务、篇目、指派标识。启动时重新检查每篇有效独立标注员人数、正文、指南及最终负责人，成功返回 ANNOTATING。`items` 不应重复引用同一正文修订。

查询任务返回任务标题、指南版本、期限、阶段及获准查看的篇目信息。管理员和任务指定裁定员可查看指派进度，标注员仅查看本人有效指派的已启动任务。管理者可查阅失效指派的历史状态。个人任务的 `allowedActions` 在本阶段提供 `VIEW` 和 `EDIT`，仅用于界面入口，根据阶段、提交状态和期限推导。具体工作台保存和相应复核按钮权限随阶段2实现。

每条本人待办返回 `assignmentId`、`taskItemId`、`taskId`、`documentTitle`、`revisionId`、`guideVersion`、`progress`、`effectiveDeadline`、`allowedActions`。个人仅获得自己可见的草稿和文书。管理视图仅按授权显示统计和成员指派，不提供他人未裁定草稿。被移除成员后续不可写入，历史关联继续保留。

改派请求示例：

```json
{"add":[{"userId":"U4","deadline":null}],"removeAssignmentIds":["B2"],"deadlineUpdates":[],"requestId":"replace-b2"}
```

其中 null 期限表示继承篇目或任务期限。期限修改可以通过 `deadlineUpdates` 提交 `{assignmentId, deadline}`。候选失效须更新源集合版本及任务阶段。平台内部还需要按团体与成员查询未交接有效指派，服务接口名称在平台签名确认后对齐。

## 3. 分阶段复核与个人任务（阶段2）

以下分步接口已在阶段2正式模块实现，复用同一套工作台及保存版本机制。公共规则、鉴权和数据库连接待与 web、annotation、platform 实际工程联调。

| 方法与路径 | 用途和主要字段 | 权限 |
| --- | --- | --- |
| `GET G/workspaces/annotation/{assignmentId}` | 返回 document（revisionId、text、reasonRange）、snapshot、layout、draftRev、phase、phaseContext、returnReason、allowedActions、submission | 本人有效指派；已交或截止后按授权只读 |
| `PUT G/workspaces/annotation/{assignmentId}/draft` | expectedRev、phaseContext、requestId、snapshot、layout；返回 draftRev | 本人可编辑指派 |
| `POST G/assignments/{id}/phase-submissions` | phase（CUT/ELEMENT）、draftRev、requestId，冻结该阶段副本 | 本人当前阶段可提交 |
| `GET G/task-items/{id}/phase-review` | 查询参数 phase；返回 round（含 roundNo、phaseSourceRev）、candidates、ready、metric | 该篇指定复核裁定员 |
| `POST G/task-items/{id}/phase-review/decisions` | phase、roundNo、phaseSourceRev、decision（PASS/RETURN）、reason、confirmedSnapshot、requestId；返回复核记录及统一版本 | 负责该篇复核的裁定员 |
| `POST G/assignments/{id}/submissions` | draftRev、requestId；返回正式提交回执 | 本人有效指派，完整阶段已通过 |

工作台 snapshot 使用共同标注样例中的 scopeId、revisionId、guideVersion、elements、relations。当前正式模块约定个人稿 scopeId 为 assignmentId，统一复核稿 scopeId 为 taskItemId，公共快照适配时确认该语义。首次加载 draftRev=0，保存时原样携带 phaseContext；该令牌随切分／要素通过、退回或有效参与者变化而更新。旧令牌不能继续保存。布局单独保存。示例（不含真实案件信息）：

```json
{
  "scopeId":"A2",
  "revisionId":"D1V1",
  "guideVersion":"v1.2",
  "elements":[
    {"id":"e1","seq":1,"start":0,"end":5,"code":"SF","sub":null},
    {"id":"e2","seq":2,"start":5,"end":10,"code":"SM","sub":null}
  ],
  "relations":[{"relationId":"r1","kind":"S","args":[{"op":"proposition","id":"e1"},{"op":"proposition","id":"e2"}]}]
}
```

工作台正文为“甲已交货。乙应付款。”，编辑区间 UTF-16 左闭右开，稳定 ID 与显示序号分离。具体关系合法性由 annotation 校验。未完成的草稿允许临时空类型；提交必须完成必要复核和完整校验。

个人工作台 allowedActions 使用 VIEW、SAVE、SUBMIT_PHASE、SUBMIT；当前轮提交之后只读直至复核推进或退回。复核退回显示 returnReason，仍须在新轮保存后才能再交。CUT 通过需颗粒度差异 ≤10%，ELEMENT 的一致性指标暂按 >80% 接入，具体算法、版本由 annotation 提供。确认统一切分时冻结边界与稳定 ID，确认要素后冻结要素类型。分步稿提交首次 201、重放 200；正式提交只在 RELATION 阶段开放。

正式提交请求和返回（对应 V2.4 §4.1、§4.2）：

```http
POST /api/formal/teams/G1/assignments/A2/submissions
Content-Type: application/json

{"draftRev":7,"requestId":"K7"}
```

```json
{"ok":true,"data":{"submissionId":"S2","assignmentId":"A2","draftRev":7,"submittedAt":"2026-10-20T09:59:59+08:00","stage":"REVIEWING"}}
```

上述场景假定其他所有有效指派已提交且每篇双人条件已满足。首次 HTTP 201；成功重放 HTTP 200、data 相同，包括首次提交阶段和时间。阶段未齐时返回 ANNOTATING。

关系校验失败示例 HTTP 422：

```json
{"ok":false,"code":"INVALID_ARGUMENT","message":"关系参数不符合指南","issues":[{"id":"r6","path":"args[1]","reason":"EXPECTED_GENERAL"}]}
```

## 4. 裁定（阶段3）

| 方法与路径 | 请求主要字段 | 返回 | 权限 |
| --- | --- | --- | --- |
| `GET G/task-items/{id}/candidates` | 无 | sourceSetRev、有效提交版本、差异分类及定位 | 任务已交齐，本任务裁定员 |
| `GET G/workspaces/review/{taskItemId}` | 无 | draftRev（即 reviewRev）、sourceSetRev、snapshot、sources、layout、allowedActions | 本任务裁定员；定稿后只读 |
| `PUT G/workspaces/review/{taskItemId}/draft` | expectedRev、sourceSetRev、requestId、snapshot、sources、layout | reviewRev、sourceSetRev | 本任务裁定员、对应篇目未定稿 |
| `POST G/task-items/{id}/disputes` | sourceSetRev、entryRef、kind、opinions、requestId | disputeId、status | 本任务裁定员 |
| `POST G/task-items/{id}/disputes/{disputeId}/resolution` | decision、expertRef、reason、requestId | disputeId、status、resolvedAt | 有处理权限的裁定员 |
| `POST G/task-items/{id}/final` | reviewRev、sourceSetRev、requestId | finalId、finalizedAt、stage | 该篇最终裁定负责人 |

争议接口为保证专家裁决记录完整所拟定的阶段3补充，专家可线下参与，裁定员录入结论。候选集合变化时旧裁定稿保留，保存/定稿前须重新获取候选并确认映射。裁定稿 `sources` 每项至少包括 targetId、sourceSubmissionId、sourceEntryId、decision、reason；操作者由会话取得。手工新增须记录原因。

```json
{"reviewRev":5,"sourceSetRev":3,"requestId":"final-a-1"}
```

```json
{"ok":true,"data":{"finalId":"F1","finalizedAt":"2026-10-20T10:20:00+08:00","stage":"REVIEWING"}}
```

最后一篇定稿时 stage 为 OUTPUT。已确认定稿的篇目不会因其他篇目调整而解锁。遇到任务未交齐返回 INVALID_STATE，来源变化返回 SOURCE_CHANGED，稿件修订冲突返回 DRAFT_CHANGED。

## 5. 成果交换（阶段4）

| 方法与路径 | 请求主要字段 | 返回 | 权限 |
| --- | --- | --- | --- |
| `POST G/exports` | finalIds、formats、requestId | exportId、status、manifest | 有输出权限的本团管理员 |
| `GET G/exports` | 可选状态与分页 | exports、total | 本团管理员 |
| `GET G/exports/{id}/file` | 无 | 文件流；未生成完成时返回状态 | 下载时重新核验团体权限 |
| `POST G/workspaces/annotation/{assignmentId}/imports` | 文件、expectedRev、requestId（multipart） | draftRev、importReport | 本人有权编辑的指派 |

导出请求样例：

```json
{"finalIds":["F1","F2"],"formats":["JSON","CSV","SVG"],"requestId":"export-1"}
```

清单每项绑定 finalId、revisionId、guideVersion、graph、文件名和校验值。导出记录状态可为 PENDING、GENERATING、COMPLETED、FAILED 或 CANCELLED；前端从清单取得固定图数据，生成 SVG、PNG、JPG，按同一版本组合进后端数据包。后端处理 JSON、CSV，Excel 按阶段4共同格式实现。

JSON 至少含 `schema_version`、`document_id`、`revision_id`、`guideline_version`、`text`、`reason_range`、`propositions`、`relations`、`groups`、`final_id`、来源与确认人。索引采用完整正文的 Unicode 码点区间（左闭右开），保留非命题要素类型、稳定 ID、嵌套参数次序及引用目标。发布实际交换 schema 前，与 annotation、web 共同完成样例往返校验。
