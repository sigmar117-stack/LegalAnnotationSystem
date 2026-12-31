# 阶段3 人工比对与定稿

## 实现范围

- 全任务未定稿篇目的有效指派收齐正式稿后，任务裁定员可查询当前篇目候选；按有效指派、冻结正文与指南版本隔离候选。
- 通过 annotation 接口取得带规则版本的边界、标签、关系指向、方向或类型差异。裁定稿保留修订号、候选版本和逐条来源。
- 支持跨稿采纳、重标和手工新增，逐一核查嵌套关系及参数的原提交与目标映射，保留操作者和处理理由。
- 支持一般分歧与核心争议记录、协商处理、专家或项目负责人裁决。专家结论作为对应指南版本的疑难问题记录；复核修复后普通及核心 OPEN 争议均须处理才能定稿。
- 最终裁定负责人在统一任务锁内核对来源及裁定稿版本、争议、完整校验，冻结正式定稿和论证图。定稿后不可编辑或改派，最后一篇完成时任务进入 OUTPUT。

## 代码与存储

接口见 [正式 API](../api/formal.md) 第4节；业务位于 FormalReviewService、FormalReviewSources、FormalReviewController。持久化由 FormalReviewMapper 和 MyBatisFormalReviewStore 实现，使用阶段1、2同一事务。SQL 新增 formal_review_draft（每篇每修订唯一、保留旧修订）、formal_dispute（保留争议及解决记录）、formal_final（每篇唯一，关联准确的稿件修订与源版本）和 formal_review_request。来源记录随每个不可变裁定稿及定稿的 JSON 一起保存，定稿同时冻结所有当时有效的候选提交 ID。

阶段3分支 feat/formal-review 基于 feat/formal-submit；公共工程合入及集成验收后再按团队约定合并。

## 联调依赖

| 模块 | 待对接内容 |
| --- | --- |
| annotation | FormalAnnotationAccess.differences，返回真实差异分类、规则版本与可复现定位 ID；继续提供完整校验和从冻结快照构图。疑难问题记录由规则负责人评审并纳入共用指南。 |
| platform | 实际会话与角色授权、冻结正文、审计和同一 READ COMMITTED 事务；统一异常返回 issues、currentRev、sourceSetRev；初始化 SQL 与 JSON 序列化 |
| web | 候选及差异展示，来源逐条映射编辑，draftRev/sourceSetRev 双版本校验，争议和专家结论录入，定稿回执及只读查看 |

## 验证

JDK 17 运行 `powershell -File server/scripts/test-formal-stage1.ps1`，使用 `-DependencyClasspath` 可执行 Spring MVC、MyBatis 和 Jackson 检查。用合成文书验证阶段1、2回归，任务未交齐拒绝候选、同正文不同篇目来源隔离、嵌套参数映射、手工新增理由、并发修改版本冲突、一般及核心争议处理、审计失败回滚、定稿后改派其他篇目、重新收齐及旧裁定稿拒绝、最后一篇定稿并进入 OUTPUT、相同请求并发重放。

公共后端及真实规则实现尚未合入，业务测试使用明确的内存事务及规则替身；真实 MySQL 多连接锁、真实差异识别与构图、系统跨设备联调仍待验证。
