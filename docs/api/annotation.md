# 工作台快照与 v1.2 标注规则

正式标注、教师答案、学生作答共用同一种快照。工作台返回的正文与修订绑定。保存时保留服务端发下来的 scopeId、revisionId、guideVersion，图元坐标另存为 layout。

```json
{
  "scopeId": "assignment-1",
  "revisionId": "revision-1",
  "guideVersion": "v1.2",
  "elements": [
    {"id":"e1","seq":1,"start":0,"end":5,"code":"SF","sub":null},
    {"id":"e2","seq":2,"start":5,"end":10,"code":"SM","sub":null}
  ],
  "relations": [
    {"relationId":"r1","kind":"S","args":[{"op":"proposition","id":"e1"},{"op":"proposition","id":"e2"}]}
  ]
}
```

例中正文为“甲已交货。乙应付款。”，首句在全文的区间为 [0,5)，支持关系显示为 `S(P1,P2)`。id 是引用键，seq 是按原文顺序生成的命题序号。工作台按 UTF-16 码元计数，正式交换文件按 Unicode 码点计数，转换由交换模块完成。

## 片段和关系

1. CUT 阶段只切分裁判理由，seq、code 和 sub 均为空。可按句选取，再调整片段边界。送审需要覆盖说理范围内的非空白内容，片段不可交叉或切开扩展汉字。
2. ELEMENT 阶段沿用统一切分。命题类型为 SF、GF、SM、GM。SM 可带 SM-C，GM 细分为 GM-L、GM-I、GM-U、GM-M、GM-O。非命题 IS、AS、SS、JG、JD、Non-O 不编号。完整名称可从组织下的 `GET /guides/v1.2` 获取。
3. RELATION 阶段在统一要素上建立 S 支持、A 反对、J 组合、M 匹配、I 同一。命题引用使用 proposition，内层关系使用 relation，引用已经保存的 relationId。关系图不能循环引用。教学工作台可同时编辑片段、类型和关系。
4. 保存草稿校验版本、区间、编号及引用，送审或交卷时增加完整性和嵌套方向检查。422 响应中的 issues 给出问题所在条目、字段和原因。个人稿用 assignmentId 标识，统一稿用 taskItemId，标准答案用 revisionId，练习作答用 exerciseItemId。

矩形只显示命题编号。同一命题合框，以斜线分隔各编号。支持为实心圆，反对为空心圆，匹配和组合为加号圆。以 `A(P3,S(P1,P2))` 为例，反对箭头指向支持关系的实心圆。匹配的第一项为个别判断或其组合，第二项为一般判断。前提、子结论和结论按关系端点推导。

## 指南版本

正式团体成员通过 `GET /api/formal/teams/{teamId}/guides/{version}` 读取内置 v1.2 或本团发布的版本。班级成员通过 `GET /api/teaching/classes/{classId}/guides/v1.2` 读取教学指南，班级不继承团体私有配置。未登录返回 401，非成员返回 403，本组织不可见的版本返回 404。

团体管理员向 `POST /api/formal/teams/{teamId}/guides` 发送完整定义。以下示例仅启用三个标签。若希望保留旧版标签，先读取旧版，保留 elements 与 parents 并追加新项，再更换 version。修改已有版本会返回 409，内置版本不可覆盖。

```json
{
  "version":"v1.3",
  "elements":[{"code":"SF","name":"个别事实判断"},{"code":"SM","name":"个别规范判断"},{"code":"SM-X","name":"补充规范"}],
  "parents":{"SM-X":"SM"}
}
```

子类使用父类型加连字符作为前缀。要素写成 `{"code":"SM","sub":"SM-X"}`。任务创建时传 guideVersion，任务后续校验使用对应的不可变定义。关系种类和命题类别保持共用规则。

## 可执行样例

[完整快照](../examples/annotation/valid.json) 对应正文“甲已交货。乙应付款。”。[11 组用例](../examples/annotation/cases.json) 各带正文、快照和保存、提交的预期错误列表。按 UTF-16 左闭右开坐标取全文。空列表代表通过，错误按条目标识、字段路径和原因排列，null 表示整稿。用 `mvn -f server/pom.xml -Dtest=ExamplesTest test` 复测。

## 比较口径

正式切分复核继续比较内部切分点的差异，取两两差异度最大值。正式要素复核沿用标签及子类的一致率。

教学和补练暂按 04 分工引用的 V2.2 §6.4 计算，版本为 `v2.2-jaccard-provisional`。该口径与仓库旧版 QL 用例中的 30/40/30 不同，待小组确认。历史作答在查询时也按现行算法计算。

1. 命题取全文区间。标签取区间、类型和子类，包含非命题。关系按引用递归展开，叶节点取命题区间，J 与 I 成员排序，S、A、M 保留方向。不推导传递关系。各维分别去重，忽略本地 ID、序号和布局。
2. 每维取交集大小除以并集大小。双方均空跳过，单边为空计零。有效维等权平均后乘 100，展示时四舍五入到一位小数。全部为空无有效分数。
3. 命题区间全对，两个标签错一个，漏掉唯一支持关系，结果为 (1 + 1/3 + 0) / 3 = 44.4%。

实现见 [Guide.java](../../server/src/main/java/cn/edu/nju/legal/annotation/Guide.java) 和 [Alignment.java](../../server/src/main/java/cn/edu/nju/legal/annotation/Alignment.java)。
