# 教学系统接口

教学账号通过 `/api/teaching/sessions` 登录。创建班级使用 `POST /api/teaching/classes` 并发送 name，创建人获得该班老师身份。加入班级使用 `POST /api/teaching/memberships` 并发送 classCode，加入人获得该班学生身份。刷新会话即可看到班级。下文路径相对 `/api/teaching/classes/{classId}`。

## 教师操作

- `GET /api/teaching/classes/{classId}` 查询班级本身，返回 id、name 和 classCode。成员名单使用 `GET /members`。文书导入和修订见[公共接口](common.md)第 5 节。
- 标准答案从 `GET /workspaces/answer/{revisionId}` 进入。保存草稿后，向 `POST /revisions/{revisionId}/answers` 提交 draftRev 和 requestId，形成一个答案版本。
- `POST /exercises` 面向全班布置练习。`GET /exercises` 获取列表。`PUT /exercises/{exerciseId}` 调整名称、篇目、截止时间及到期公布选项，另传 expectedRev，取自原练习的 revision。保留篇目沿用原作答，撤下的篇目不再提供入口。已提前结束或已公布的练习不可再编辑。

```json
{
  "name":"民事裁判理由练习",
  "deadline":"2030-06-20T10:00:00Z",
  "autoPublish":true,
  "items":[{"revisionId":"revision-1"}],
  "requestId":"create-1"
}
```

`POST /exercises/{exerciseId}/close` 提前结束，`POST /exercises/{exerciseId}/publish` 手动公布答案，均发送 requestId。服务按截止时间即时限制提交。开启自动公布后，到期后首次访问练习服务时检查所有篇目的标准答案，齐备后一次性绑定答案版本。提前结束同样触发此检查。教师后续修改标准答案不会覆盖已公布版本。

## 作答与成绩

1. 班级成员通过 `GET /exercise-items` 查看本人各篇的状态及截止时间，再用 `GET /workspaces/exercise/{exerciseItemId}` 打开工作台。教师也可试做，记录与标准答案分开。
2. 作答和标准答案均在工作台路径后加 `/draft`，用 PUT 发送 expectedRev、[snapshot](annotation.md)、layout 和 requestId。保存成功得到新 draftRev。版本冲突返回 409。
3. `POST /exercise-items/{exerciseItemId}/submissions` 发送 draftRev 和 requestId。截止、提前结束或公布答案前可重交，返回 attemptNo。网络重试沿用同一 requestId，主动重新提交改用新值。
4. 学生通过 `GET /exercise-items/{exerciseItemId}/feedback` 查询本人状态。只有本人已交且已公布时才附带标准答案、最近一次提交和相似率。
5. 老师通过 `GET /exercises/{exerciseId}/statistics` 查完成情况和排名。全部有效篇目至少各交一次即为完成。按每篇最近一次提交的相似率取算术平均，再按完成学生计算班级均值，同分并列。答案未齐时仅统计完成情况。教师试做不计入人数、均值和排名。

## 公布后补练

成绩页通过 GET /workspaces/retry/{exerciseItemId} 打开最近补练草稿。首次以本人最后一次正式交卷为起点。学生已交卷并且答案已公布时才开放，截止后仍可补练。保存使用同路径下的 PUT /draft，提交使用 POST /exercise-items/{exerciseItemId}/retries，字段沿用正式作答。回执中的 evaluation 给出相似率、算法版本和核对建议。

补练按 retry 独立编号。反馈接口单独返回最近一次补练结果和次数，正式分数、完成状态和班级排名始终取 exercise 记录。
