# 正式标注逻辑模型

## 1. 对象及归属

以下名称为正式模块逻辑对象与主要表。公共账号、团体、正文和指南引用待与平台、annotation 的实际主键类型对齐。外部正文通过冻结修订引用，导出时按修订读取原文。

| 表 | 核心字段 | 约束与职责 |
| --- | --- | --- |
| formal_task | id、team_id、name、guide_version、deadline、stage、created_by、created_at | 团体内任务；启动后指南版本固定；所有改变任务收稿状态的操作先锁任务行 |
| formal_task_item | id、task_id、revision_id、deadline、final_curator_id、source_set_rev、confirmed_cut_rev、confirmed_element_rev | 同任务正文修订唯一；由任务归属决定访问权限；候选集合的版本递增；记录统一切分与要素版 |
| formal_task_curator | task_id、user_id | 组合唯一；用户须具有有效裁定员身份；最终裁定责任由篇目字段决定 |
| formal_assignment | id、task_item_id、user_id、deadline、active、progress、replaces_assignment_id | 同篇目同用户最多一条有效指派；历史指派留存；结束资格不可删除已有稿 |
| formal_review_round | id、task_item_id、phase、round_no、phase_source_rev、status、metric_version、metrics、reviewer_id、reason、confirmed_snapshot、confirmed_at | 记录 CUT 或 ELEMENT 阶段复核；同篇目阶段轮次唯一；阶段候选变化时 phase_source_rev 递增；通过时保存统一版本 |
| formal_phase_submission | id、round_id、assignment_id、draft_rev、request_id、snapshot_json、submitted_at | 每个复核轮次每个有效指派最多一份阶段稿；退回开启新轮次，旧记录保留 |
| formal_draft | assignment_id、rev、snapshot_json、layout_json、updated_at | 单指派当前草稿；初始 rev=0；更新通过期望修订号校验；提交后关闭编辑 |
| formal_submission | id、assignment_id、request_id、draft_rev、revision_id、guide_version、element_rev、snapshot_json、graph_json、submitted_at、stage_at_submit | 每条指派最多一份正式稿；快照、图结构和回执阶段冻结；重复成功请求读取原回执 |
| formal_review_draft | task_item_id、rev、source_set_rev、snapshot_json、layout_json、updated_by、updated_at | 按篇目和修订号保留历次稿件，最新修订是当前稿；源集合变化后必须重新对齐 |
| 裁定来源（逻辑对象） | review_version、target_id、source_submission_id、source_entry_id、decision、actor_id、reason | 随 formal_review_draft 和 formal_final 不可变 JSON 保存；手工新增可无源提交但须理由 |
| formal_dispute | id、task_item_id、source_set_rev、entry_ref、kind、opinions、decision、expert_ref、reason、status、resolved_by、resolved_at | 一般协商及核心争议记录；任何未处理争议阻止定稿 |
| formal_final | id、task_item_id、review_rev、source_set_rev、revision_id、guide_version、snapshot_json、graph_json、sources_json、finalized_by、finalized_at | 每篇一份只读最终稿；保存定稿确认时全部来源版本；导出引用此记录 |
| formal_export | id、team_id、request_id、created_by、formats、manifest_json、status、created_at、artifact_ref、checksum、failure_reason | 固定定稿清单；按请求记录生成、失败、取消及下载情况；下载复查团体权限 |
| formal_curator_handoff | id、task_id、from_user_id、to_user_id、affected_items_json、actor_id、reason、handed_off_at | 记录任务裁定授权及未定稿篇目责任的交接，历史定稿负责人保留 |

物理实现以 `server/sql/03-formal.sql` 为准，当前共16张表。统一切分/要素版本通过相应 PASSED formal_review_round.id 确定，阶段稿、正式稿、裁定稿、争议、定稿与导出记录的详情保存于 payload JSON。formal_task_request、formal_workspace_request、formal_review_request 保存对应操作回执。formal_export 的 ZIP 使用 artifact LONGBLOB 并固定 SHA-256；来源作为逻辑对象随稿保存。

业务关键操作日志由公共 audit 接口提供。成功的审计事件与业务记录使用同一事务。候选源集合变化、统一切分复核、正式提交、裁定确认等关键记录保留历史。保存草稿的重试结果可使用公共请求记录机制，若平台未定义则由正式模块为变更接口以操作、作用域、请求号建立唯一记录，并保存请求摘要和原响应。

```mermaid
erDiagram
    FORMAL_TASK ||--o{ FORMAL_TASK_ITEM : contains
    FORMAL_TASK ||--o{ FORMAL_TASK_CURATOR : authorizes
    FORMAL_TASK_ITEM ||--o{ FORMAL_ASSIGNMENT : assigns
    FORMAL_TASK_ITEM ||--o{ FORMAL_REVIEW_ROUND : reviews
    FORMAL_REVIEW_ROUND ||--o{ FORMAL_PHASE_SUBMISSION : collects
    FORMAL_ASSIGNMENT ||--o{ FORMAL_PHASE_SUBMISSION : submits
    FORMAL_ASSIGNMENT ||--o| FORMAL_DRAFT : edits
    FORMAL_ASSIGNMENT ||--o| FORMAL_SUBMISSION : submits
    FORMAL_TASK_ITEM ||--o| FORMAL_REVIEW_DRAFT : adjudicates
    FORMAL_TASK_ITEM ||--o{ FORMAL_DISPUTE : records
    FORMAL_REVIEW_DRAFT ||--o{ FORMAL_REVIEW_SOURCE : traces
    FORMAL_SUBMISSION |o--o{ FORMAL_REVIEW_SOURCE : references
    FORMAL_TASK_ITEM ||--o| FORMAL_FINAL : finalizes
```

## 2. 业务状态及授权

任务 stage：`DRAFT` → `ANNOTATING` → `REVIEWING` → `OUTPUT`。任务级状态与个人进度、复核阶段、篇目是否定稿分开。默认状态为 DRAFT。启动校验成员、正文修订、指南可用、截止日期、每篇裁定责任和双人指派。启动成功进入 ANNOTATING。

篇目阶段在标注期间按独立切分、颗粒度待复核、统一切分、要素标注及复核、独立关系标注、完整提交推进。复核未通过时记录退回理由，开启下一轮；确认的切分和要素版本作为之后的冻结输入，改变版本需要重新核对受影响草稿。完整稿才计入收稿统计。已提交指派保留其不可变版本。

| 操作 | 允许条件 | 结果 |
| --- | --- | --- |
| 保存个人稿 | 本人、当前团体、有效指派、相应标注步骤、未过截止、rev 匹配 | rev 递增，任务阶段不因保存而改变 |
| 提交完整稿 | 本人有效指派、任务 ANNOTATING、通过必要复核、未过截止、当前稿完整有效 | 新增唯一正式稿；更新本人进度；符合全任务条件时改变为 REVIEWING |
| 调整指派/退回 | 本团授权操作者、未定稿篇目；调整后仍按双人门槛判定任务 | 取消旧资格并保存历史；源集合变更递增 source_set_rev；未交齐时任务回到 ANNOTATING |
| 查询与保存裁定稿 | 当任务 REVIEWING 且该篇未定稿，用户为有效的任务裁定员；保存时同时核验稿版本及 sourceSetRev | 返回同任务且有效指派的正式候选；裁定稿修订递增 |
| 交接裁定责任 | 本团管理员，未 OUTPUT，接任者为本团有效裁定员 | 同任务所有未定稿篇目责任及任务裁定权限转移，记录历史；已定稿篇目不变 |
| 定稿 | 当前篇目最终裁定负责人，任务 REVIEWING，裁定稿和源集合匹配，无未处理争议、通过完整验证 | 新增唯一最终稿并锁定；所有篇目定稿后进入 OUTPUT |
| 查询定稿 | 本团管理员、任务现任裁定员或该篇有效标注员 | 只读清单和冻结详情；管理员仅在 OUTPUT 可选择导出 |
| 成果导出 | 有导出权限的本团管理员；任务已进入 OUTPUT，目标定稿存在并获准 | 冻结导出清单，生成或重试成果；不改变定稿 |

任务重新进入 ANNOTATING 时，已定稿篇目保持锁定且作为已完成篇目纳入整体进度。使用团体身份时还必须检查资源所属任务和指派关系。前端的 allowedActions 由服务端推导，写入时重新授权。

## 3. 收稿事务及并发保证

1. 从正式域会话取得 actorId，在同一事务取得团体成员权限 SHARED 锁，再确认团体及角色。平台角色撤销/成员移除取得 EXCLUSIVE 锁，在同一事务校验未交接责任并修改成员状态。
2. 用任务 ID 锁定任务行，再读取有效指派、草稿、篇目冻结版本和原提交回执。改派、退回、定稿等改变阶段的操作使用同一任务锁顺序。
3. 先在已授权范围查找相同请求的成功回执。相同 requestId 且相同 draftRev 直接返回原回执；相同请求号但稿版本不同返回 REQUEST_CONFLICT；新请求试图重复提交返回 ALREADY_SUBMITTED。
4. 读取服务器时钟一次，当前时刻必须早于指派、篇目、任务中首个已设置的截止时间。旧修订、版本不匹配、错误工作阶段及不完整标注分别拒绝。
5. 以同一份冻结草稿调用 annotation 的完整校验和构图，保存 snapshot 与 graph；按 assignment_id 唯一写入正式稿。更新指派状态，递增候选源集合版本，并写审计记录。
6. 在任务锁内从所有未定稿篇目统计有效指派。人数按账号去重。设 pending 为提交前未交有效指派数，underAssigned 为有效人数少于两人的未定稿篇目数。在本次指派有效且未提交的前提下，`pending == 1 && underAssigned == 0` 才进入 REVIEWING；否则保持 ANNOTATING。
7. 将本次结果阶段写入 stage_at_submit。整个事务成功提交后才返回回执。任何必要写入失败都回滚；不存在只有提交状态而没有对应正式稿的成功情况。

V2.4 的构图示例采用嵌套树。接口快照仍使用稳定要素和关系标识。annotation 对引用作完整校验、展开关系树并构图，正式模块按原草稿和返回结果冻结数据。布局坐标属于展示信息，关系方向和图元来源不可丢失。

## 4. 裁定及来源变更

sourceSetRev 随有效候选集合的新增、替换或失效而递增。仅修改期限且来源保持一致时无需改变。裁定稿保存与最终确认同时校验 reviewRev 和 sourceSetRev，避免使用旧候选或旧编辑稿覆盖最新结果。

采纳来源中的要素时，将原提交标识及条目标识映射至目标裁定条目。采纳关系时须把每个叶节点及嵌套关系映射到裁定稿真实标识，缺少映射时返回可定位问题。不能按显示序号直接跨稿关联。一般分歧记录协商理由和处理结论，核心争议记录专家决定与适用范围，尚有 OPEN 争议时不得定稿。任务裁定员可以在收齐后查询历次裁定稿与失效正式稿，但失效稿不纳入当前候选。

## 5. 导出和导入约束

导出清单绑定 finalId、revisionId、guideVersion、格式和文件校验值。导出过程读取冻结结果，结合对应正文修订、指南及历史来源。由 web 生成图示时使用同一清单的 graph 和 snapshot，并按定稿号命名防止同名覆盖。CSV 使用 UTF-8 BOM。JSON 使用 UTF-8、固定 schema_version 和 Unicode 码点索引，完整保存嵌套引用。

再导入只接受经过完整验证且正文和指南相容的交换文件。校验版本、文本和范围、要素类型、标识及嵌套关系。验证整份输入后创建新 ID 并重写引用，保存到有权限的草稿。不得直接建立正式提交或定稿身份。含扩展汉字的索引往返检查见 [scenarios.json](../examples/formal/scenarios.json)。
