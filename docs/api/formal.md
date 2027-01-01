# 正式标注 API 契约

阶段1至4的路径已在正式模块实现。字段和状态语义用于前后端联调。正式实现应跟随 `docs/api/common.md` 与 `docs/api/annotation.md` 的公共约定，变更在对应 PR 中同步给调用方。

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

草稿及裁定稿请求摘要区分 JSON 数字、字符串、布尔值、null 和数组；同值数字（如 1 和 1.0）按数字值比较。旧非空布局摘要可能不区分类型，只有能用对应已保存版本核对完整请求时才允许重放。旧个人稿若被覆盖而无法核对，则返回 REQUEST_CONFLICT，请读取当前稿后再决定是否以新号保存；非布局操作和空布局回执继续使用原摘要。

## 2. 任务与指派（阶段1）

| 方法与路径 | 请求主要字段 | 成功返回 | 权限 |
| --- | --- | --- | --- |
| `POST G/tasks` | name、guideVersion、deadline、defaultCuratorId、curatorIds、items、requestId | taskId、stage、items | 本团管理员 |
| `POST G/tasks/{id}/start` | requestId | taskId、stage、items | 本团管理员 |
| `GET G/tasks` | 可选 stage，page 从 1 开始，size 默认 50、最多 200 | tasks、total | 管理员和任务指定裁定员看到 curatorIds 及全体指派，其他标注员仅看到本人有效指派 |
| `GET G/assignments` | 可选 progress，page 从 1 开始，size 默认 50、最多 200 | assignments、total | 标注员，仅本人 |
| `PATCH G/task-items/{id}/assignments` | add、removeAssignmentIds、deadlineUpdates、requestId | item、assignments、stage、sourceSetRev | 本团管理员且篇目未定稿 |
| `GET G/members/{id}/formal-handoff` | 无 | assignments、curatorResponsibilities | 本团管理员 |
| `PATCH G/tasks/{id}/curators` | fromUserId、toUserId、reason、requestId | taskId、stage、items | 本团管理员，任务未进入 OUTPUT |

成员页可用 `formal-handoff` 查询当前的标注指派与裁定责任，并按返回的 `taskId` 打开任务进行改派。实际撤销身份或移除成员时，服务端仍在写事务内按本次操作重新核对待交接责任。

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

创建保存 DRAFT。返回任务、篇目、指派标识。启动时重新检查每篇是否有至少两名不同的有效标注员，并检查正文、指南及最终负责人，成功返回 ANNOTATING。`items` 不应重复引用同一正文修订。

查询任务返回任务标题、指南版本、期限、阶段及获准查看的篇目信息。管理员和任务指定裁定员可查看指派进度，标注员仅查看本人有效指派的已启动任务。管理者可查阅失效指派的历史状态。个人待办的 `allowedActions` 提供 `VIEW` 作为打开工作台的入口；实际 SAVE、SUBMIT_PHASE、SUBMIT 操作须以工作台实时返回的 allowedActions 为准。

每条本人待办返回 `assignmentId`、`taskItemId`、`taskId`、`documentTitle`、`revisionId`、`guideVersion`、`progress`、`effectiveDeadline`、`allowedActions`。个人仅获得自己可见的草稿和文书。管理视图仅按授权显示统计和成员指派，不提供他人未裁定草稿。被移除成员后续不可写入，历史关联继续保留。

改派请求示例：

```json
{"add":[{"userId":"U4","deadline":null,"replacesAssignmentId":"B2"}],"removeAssignmentIds":["B2"],"deadlineUpdates":[],"requestId":"replace-b2"}
```

其中 null 期限表示继承篇目或任务期限。期限修改可以通过 `deadlineUpdates` 提交 `{assignmentId, deadline}`。跨账号替换时使用可选 replacesAssignmentId 明确本次移除的原指派，不能重复使用同一原指派；已有旧稿保留。候选失效须更新源集合版本及任务阶段。

未交接查询的 curatorResponsibilities 为 `[{taskId,taskName,stage,finalItemIds}]`，包含尚未进入 OUTPUT 的任务裁定权限；finalItemIds 仅列出该成员负责的未定稿篇目，协助裁定员可能为空。管理员按任务交接原裁定员的全部未定稿篇目和任务裁定权限：

```json
{"fromUserId":"CUR1","toUserId":"CUR2","reason":"原负责人离团","requestId":"handoff-1"}
```

CUR2 必须是本团当前有效裁定员。原任务裁定授权撤销，新增或复用 CUR2；已定稿篇目的历史负责人和定稿保持冻结，未定稿篇目更新负责人，任务阶段、源集合版本和既有稿件保留。记录原因、操作者及受影响篇目。旧负责人后续不得以原裁定权限继续修改或读取候选；其他独立身份按原授权判断。

平台通过 FormalTaskService.memberHandoff 查询完整责任。移除成员、本人退团或撤销身份前，必须在实际成员/身份修改的同一个 REQUIRED 数据库事务中调用 requireMemberHandoffComplete(teamId,actorId,memberId,removedRoles)，存在对应未交接责任时返回 INVALID_STATE。该方法允许本团管理员或当前成员本人执行自己的交接检查，实际成员操作权限仍由平台判断。FormalPlatformAccess.lockMembershipScope(teamId,mode) 使用团体成员权限锁：正式业务在校验身份及锁任务之前取得 SHARED，平台改变身份/成员时取得 EXCLUSIVE（例如 MySQL 团体稳定记录 FOR SHARE / FOR UPDATE）；锁保持至最外层事务完成。所有平台身份变更与正式任务写入使用一致锁顺序。

## 3. 分阶段复核与个人任务（阶段2）

以下分步接口已在阶段2正式模块实现，复用同一套工作台及保存版本机制。公共规则、鉴权和数据库连接待与 web、annotation、platform 实际工程联调。

| 方法与路径 | 用途和主要字段 | 权限 |
| --- | --- | --- |
| `GET G/workspaces/annotation/{assignmentId}` | 返回 document（revisionId、text、reasonRange）、snapshot、layout、draftRev、phase、phaseContext、returnReason、allowedActions、submission | 本人有效指派；已交或截止后按授权只读 |
| `PUT G/workspaces/annotation/{assignmentId}/draft` | expectedRev、phaseContext、requestId、snapshot、layout；返回 draftRev | 本人可编辑指派 |
| `POST G/assignments/{id}/phase-submissions` | phase（CUT/ELEMENT）、draftRev、requestId，冻结该阶段副本 | 本人当前阶段可提交 |
| `GET G/task-items/{id}/phase-review` | 查询参数 phase；返回 round（含 roundNo、phaseSourceRev）、candidates、ready、metric、submittedCount、document | 该篇指定复核裁定员 |
| `GET G/task-items/{id}/phase-review/history` | 查询参数 phase；返回只读轮次编号、人数、源版本、状态、current、指标、复核人、退回理由及时间；current=false 可区分因改派失效的旧 OPEN 轮次 | 该篇指定复核裁定员 |
| `POST G/task-items/{id}/phase-review/decisions` | phase、roundNo、phaseSourceRev、decision（PASS/RETURN）、reason、confirmedSnapshot、requestId；返回复核记录及统一版本 | 负责该篇复核的裁定员 |
| `POST G/assignments/{id}/submissions` | draftRev、requestId；返回正式提交回执 | 本人有效指派，完整阶段已通过 |

工作台 snapshot 使用共同标注样例中的 scopeId、revisionId、guideVersion、elements、relations。当前正式模块约定个人稿 scopeId 为 assignmentId，统一复核稿 scopeId 为 taskItemId。首次加载 draftRev=0，保存时原样携带 phaseContext；该令牌随切分／要素通过、退回或有效参与者变化而更新。旧令牌不能继续保存。当前阶段最近的退回理由在后续轮次收稿中保持可见，阶段通过后清除。分步复核未收齐时 candidates 为空且 metric 为空，仅返回 submittedCount 和轮次信息；收齐后才返回稿件，兼任标注员的裁定员也适用。布局单独保存。示例（不含真实案件信息）：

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

多篇任务的正式裁定按《软件设计说明书》V2.4 §1.1、§5.4–5.5 和正式标注分工执行。

- **分步复核按篇进行。** 切分和要素阶段按当前篇目的当前轮次收稿，达到本轮条件即可复核。
- **整项任务交齐后开放正式裁定。** 每个未定稿篇目须有至少两名不同的有效标注员，且所有有效指派均已提交正式稿。任务进入 REVIEWING 后，服务端仍在同一任务事务里核对收稿条件。提前请求候选、未定稿裁定稿及其历史，或尝试写入正式裁定，均返回 `409 INVALID_STATE`。
- **定稿按篇确认。** 每篇由指定的最终裁定负责人定稿，所有篇目定稿后任务进入 OUTPUT，管理员才可归档导出。改派使任一未定稿篇目缺稿或人数不足时，任务回到 ANNOTATING，待重新收齐后恢复正式裁定。已定稿成果及其授权历史可继续只读查看。

| 方法与路径 | 请求主要字段 | 返回 | 权限 |
| --- | --- | --- | --- |
| `GET G/task-items/{id}/candidates` | 无 | taskItemId、sourceSetRev、candidates（userId、submission）、differenceReport（ruleVersion、differences） | 任务已交齐，本任务裁定员 |
| `GET G/task-items/{id}/submission-history` | 无 | userId、active、冻结 submission 列表 | 任务已交齐或该篇已定稿，本任务裁定员 |
| `GET G/workspaces/review/{taskItemId}` | 无 | document、draftRev（即 reviewRev）、sourceSetRev、draftSourceSetRev、snapshot、sources、layout、disputes、allowedActions、finalRecord | 本任务裁定员；定稿后只读 |
| `GET G/workspaces/review/{taskItemId}/history` | 无 | 历次 ReviewDraft（修订号、来源、快照及操作人） | 任务已交齐或该篇已定稿，本任务裁定员 |
| `PUT G/workspaces/review/{taskItemId}/draft` | expectedRev、sourceSetRev、requestId、snapshot、sources、layout | reviewRev、sourceSetRev | 本任务裁定员、对应篇目未定稿 |
| `POST G/task-items/{id}/disputes` | sourceSetRev、entryRef、kind、opinions、requestId | disputeId、status | 本任务裁定员 |
| `POST G/task-items/{id}/disputes/{disputeId}/resolution` | sourceSetRev、decision、expertRef、reason、requestId | disputeId、status、resolvedAt | 本任务裁定员 |
| `POST G/task-items/{id}/final` | reviewRev、sourceSetRev、requestId | finalId、finalizedAt、stage | 该篇最终裁定负责人 |
| `GET G/finals` | 可选 taskId、page、size | finals、total | 对本团定稿有只读查看权限的用户 |
| `GET G/finals/{finalId}` | 无 | summary、document、snapshot、graph、layout、allowedActions | 对该篇定稿有只读查看权限的用户 |

候选包含当前有效指派的冻结提交，提交 ID 为 `candidates[].submission.id`。差异由 annotation 提供稳定的 id、kind（BOUNDARY、LABEL、RELATION_TARGET、RELATION_DIRECTION、RELATION_KIND）、range、entries（submissionId、entryId）、description 以及规则版本。相同候选集合和规则版本应生成可复现的定位 ID。

首次裁定稿为空，draftRev 为 0；snapshot.scopeId 为 taskItemId。工作台的 sourceSetRev 表示当前候选版本，draftSourceSetRev 表示当前稿保存时的候选版本。二者不同时，前端须重新比对候选、修正来源，携带最新 sourceSetRev 与原 draftRev 保存新版。已定稿篇目使用冻结定稿只读查看。

裁定稿 `sources` 逐条记录目标条目、原提交、原条目及处理决定。每个目标条目至少一条有效来源。decision 取 ADOPT（采纳）、REANNOTATE（重标，需理由）或 MANUAL（手工新增，需理由且原提交、原条目为 null）。ADOPT 要素须与原稿的区间和类型相符，关系的每个参数按同一来源稿的 ID 映射到目标稿，嵌套关系同样适用。跨稿采纳时允许目标要素记录多个原条目映射。示例：

```json
[
  {"targetId":"t1","sourceSubmissionId":"S1","sourceEntryId":"e1","decision":"ADOPT","reason":null},
  {"targetId":"t1","sourceSubmissionId":"S2","sourceEntryId":"e1","decision":"ADOPT","reason":"映射乙稿关系端点"},
  {"targetId":"t2","sourceSubmissionId":"S2","sourceEntryId":"e2","decision":"ADOPT","reason":null},
  {"targetId":"tr1","sourceSubmissionId":"S2","sourceEntryId":"r1","decision":"ADOPT","reason":null}
]
```

争议 kind 为 GENERAL 或 CORE，opinions 为 `[{participantRef,text}]`，entryRef 可指向差异 ID、裁定条目 ID 或 `submissionId:entryId`。核心争议由裁定员录入专家或项目负责人的决定、身份引用及理由，作为该指南版本的疑难问题记录。处理时须传当前 sourceSetRev；改派后原争议保留并可在重新比对之后处理。普通分歧也须记录协商处理结论与理由；所有 OPEN 争议均阻止定稿。工作台 allowedActions 可包含 VIEW、SAVE、DISPUTE、RESOLVE_DISPUTE、FINALIZE。所有操作者由会话获取。

独立定稿清单用于成果查看及首次导出选择。每项包含 finalId、taskId、taskItemId、title、revisionId、guideVersion、finalizedAt、stage、exportable。本团管理员、任务现任裁定员、该篇有效指派的标注员可按各自范围查询；已定稿的单篇可只读查看，管理员仅在任务 OUTPUT 时得到 exportable=true。详情不暴露原始候选稿、其他人的来源映射或协商意见，allowedActions 仅 VIEW。历史候选/裁定稿仍须经任务裁定员权限，失效正式稿 history 中 active=false，不纳入当前 candidates。

```json
{"reviewRev":5,"sourceSetRev":3,"requestId":"final-a-1"}
```

```json
{"ok":true,"data":{"finalId":"F1","finalizedAt":"2026-10-20T10:20:00+08:00","stage":"REVIEWING"}}
```

首次创建争议或定稿返回 201，成功的原请求重放返回 200 和相同回执。最后一篇定稿时 stage 为 OUTPUT。已确认定稿的篇目不会因其他篇目调整而解锁。遇到任务未交齐或存在未处理争议返回 INVALID_STATE，来源变化返回 SOURCE_CHANGED（附当前 sourceSetRev），稿件修订冲突返回 DRAFT_CHANGED（附当前 currentRev）。来源映射无效返回 422 和定位 issues，例如 SOURCE_ENDPOINT_MAPPING_REQUIRED。

## 5. 成果交换（阶段4）

| 方法与路径 | 请求主要字段 | 返回 | 权限 |
| --- | --- | --- | --- |
| `POST G/exports` | finalIds、formats、requestId | exportId、status、formats、finalIds、manifest、archiveSha256、failureReason、createdAt、updatedAt | 本团管理员，选择已进入 OUTPUT 的任务中的定稿 |
| `GET G/exports` | 可选 status、page（默认1）、size（默认50，最大200） | exports、total | 本团管理员 |
| `GET G/exports/{id}/file` | 无 | application/zip 文件流或未完成时的 ok/data 状态；完成时附 X-Archive-SHA256 | 下载时重新核验团体权限 |
| `POST G/exports/{id}/cancel` | 无 | 取消后的导出记录 | 本团管理员，记录为 PENDING 或 FAILED |
| `POST G/workspaces/annotation/{assignmentId}/imports` | file、expectedRev、phaseContext、requestId（multipart） | draftRev、importReport | 本人有权编辑的指派 |

管理员先用 GET G/finals 获取 exportable=true 的记录，从其中选择 finalIds。导出历史在数据库按团体、状态、时间、分页范围读取。

导出请求样例：

```json
{"finalIds":["F1","F2"],"formats":["JSON","CSV","XLSX","SVG","PNG","JPG"],"requestId":"export-1"}
```

服务端冻结定稿、正文修订、图和布局并归档 ZIP。首次创建返回 201；相同请求返回同一 exportId，失败后使用原请求号及原参数重试，异参复用返回 REQUEST_CONFLICT。记录状态为 PENDING、GENERATING、COMPLETED、FAILED 或 CANCELLED；COMPLETED 表示后端数据包已完成。取消待生成或失败的记录后原请求保持 CANCELLED。下载成功之前再次检查当前团体管理员身份及归档校验值。

### 导出清单与图示合成

HTTP 中的 manifest 包含 exportId、createdAt、formats、items。每个 item 有 finalId、documentId、revisionId、guideVersion、snapshotSha256、graphInput、graphInputSha256、files、webFiles。graphInput 冻结 finalId、revisionId、guideVersion、snapshot、document、graph、layout，内部编辑区间沿用 UTF-16。files 每项包含 name、format、sha256、bytes；webFiles 每项包含 name、format、graphInputSha256。

ZIP 内保存 `manifest.json`（snake_case），按定稿 ID 命名 JSON、三份 UTF-8 BOM CSV、三工作表 XLSX。如定稿 ID 含特殊字符，则使用其 SHA-256 作为安全文件名。选择图示格式时，ZIP 额外保存 `final-<finalId>-graph-input.json`，文件字节的 SHA-256 与该清单项 graphInputSha256 相同。数据文件与图示输入文件均列入 files。

web 对下载的 ZIP 校验 archiveSha256，再按 manifest 核验文件 SHA-256。按 webFiles 指定的格式、文件名和 graphInputSha256，从对应的图示输入 JSON 或 HTTP graphInput 生成 SVG、PNG、JPG，去掉编辑辅助标记，并在原数据 ZIP 中加入实际图片。组合包中保留原 manifest，额外记录每张图片的文件名、SHA-256、finalId、graphInputSha256 作为图示校验清单；图片字节及布局渲染由前端负责。禁止使用当前未保存画面作为导出数据。

### 交换文件 schema 1.0

JSON 用 UTF-8，字段 snake_case。见 [合成交换样例](../examples/formal/exchange-v1.json)。schema_version 为交换格式版本 1.0，guideline_version 为标注指南版本。文件包含 document_id、revision_id、title、text、reason_range、propositions、relations、groups、final_id、review_rev、source_set_rev、sources、candidate_submission_ids、disputes、finalized_by、finalized_at。document_id 是平台中的文书 ID，与 revision_id 区分。

reason_range 和 propositions 中 start/end 采用全文 Unicode 码点左闭右开区间。propositions 既包括命题也包括非命题要素；seq 可空，level1 保存细分类（如 SM-C），code/sub 保留内部类型。relations 使用 relation_id、kind、args，参数用 op、id 指向稳定要素或关系 ID，列表顺序即参数顺序。groups 由 annotation 从冻结图及快照提供 id、kind、members，成员同样以 op/id 引用。来源和争议保留历史凭据。

CSV 和 XLSX 含 documents、elements、relation-members 三张表，表格区间同样为码点。documents 的正文按 text_chunk_index 从1开始拼接 text_chunk；elements 的长文本按对应定稿和要素 ID、text_chunk_index 拼接 text。关系成员的 argument_index 从0开始，保留嵌套引用。CSV 使用 BOM 及引号转义，XLSX 采用独立工作表。JSON 是完整往返格式。

### 再导入

接受 schema 1.0 的 JSON 文件。匹配当前指派的 document_id、revision_id、正文、说理范围、guideline_version 后校验完整标注、稳定 ID、引用、分组及类型。文件中的历史定稿信息用于溯源，不改变当前指派的提交或定稿身份。

导入写入当前阶段草稿并增加 draftRev。CUT 只导入切分并分配新要素 ID；ELEMENT 将文件切分映射到已确认的切分 ID 后导入标签；RELATION 仅在文件边界与类型符合统一要素版本时导入完整关系，生成新关系 ID 并递归替换参数引用。批准版本的要素 ID 保持稳定。早期阶段的关系不会进入草稿，必须经过分步复核后才能在 RELATION 阶段导入并正常提交。

调用示例（采用当前工作台实际返回的阶段令牌及修订号）：

```bash
curl -X POST -F "file=@exchange-v1.json" -F "expectedRev=0" \
  -F "phaseContext=CUT:current-round-id" -F "requestId=import-1" \
  http://localhost:8080/api/formal/teams/G2/workspaces/annotation/A1/imports
```

保留正常登录会话及当前团体上下文。成功返回 draftRev、importReport（schemaVersion、revisionId、guideVersion、phase、elementCount、relationCount、importedRelationCount、fileSha256）。重复成功请求仍须具备资源访问资格；阶段变化、旧草稿修订、非法文件及已提交状态均按正式工作台版本和权限规则处理。
