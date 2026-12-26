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

## 比较口径

算法版本 `v1.2-iou50-f1-304030`。参考[用例规则 QL-01 至 QL-03](../use-cases/use_cases.json)。同一篇文书以原文区间对齐，命题显示序号、临时 ID 和布局都不参与打分。

- 切分复核只比较正文内部切分点。将仅一方存在的点数除以两方合并去重后的点数，双方都没有切分点时差异度为零。多人复核取两两差异度最大值。要素阶段比较统一切分上的标签和子类，取两两一致率最低值。
- 评分时，两要素区间交集长度除以并集长度达到 0.5 即可配对。原文两侧的片段各自有序且互不重叠，按先后顺序一对一配对。同一段恰好被平分时优先匹配前半段。
- 要素 F1 为两倍配对数除以双方要素总数。标签 F1 只将类型及适用子类均相同的配对计入分子。关系按配对后的端点递归展开，I 和 J 同层参数顺序无关，S、A 和 M 保留方向。关系 F1 为两倍共有关系数除以双方关系数之和，双方均无关系时记为 1。
- 综合相似率按要素 30%、标签 40%、关系 30% 加权，换算成百分数后保留一位小数。例中两份稿件的切分和类型完全相同，只有一份包含支持关系，相似率为 70%。若两份关系一致，仅两处标签中有一处不同，相似率为 80%。

规则校验和比较实现见 [Guide.java](../../server/src/main/java/cn/edu/nju/legal/annotation/Guide.java) 与 [Alignment.java](../../server/src/main/java/cn/edu/nju/legal/annotation/Alignment.java)。
