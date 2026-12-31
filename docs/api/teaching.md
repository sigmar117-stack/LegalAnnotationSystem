# 教学系统接口

教学账号通过 `/api/teaching/sessions` 登录。创建班级使用 `POST /api/teaching/classes` 并发送 name，已有班级教师或已获建班授权的教学账号才能创建，其他账号返回 403。新班教师身份仅作用于该班。首次授权由数据库管理员核对账号后向 teaching_creator 插入对应的 user_id，演示初始化会授权测试教师。加入班级使用 `POST /api/teaching/memberships` 并发送 classCode，加入人获得该班学生身份。刷新会话即可看到班级。下文路径相对 `/api/teaching/classes/{classId}`。

## 教师操作

- `GET /api/teaching/classes/{classId}` 查询班级本身，返回 id、name 和 classCode。成员名单使用 `GET /members`。文书导入和修订见[公共接口](common.md)第 5 节。
- 标准答案从 `GET /workspaces/answer/{revisionId}` 进入。保存草稿后，向 `POST /revisions/{revisionId}/answers` 提交 draftRev 和 requestId，返回 answerId，形成一个答案版本。
- `POST /exercises` 面向全班布置练习。`GET /exercises` 获取列表。`PATCH /exercises/{exerciseId}`（同时保留 PUT，均发送完整配置） 调整名称、篇目、截止时间及到期公布选项，另传 expectedRev，取自原练习的 revision。保留篇目沿用原作答，撤下的篇目不再提供入口。已提前结束或已公布的练习不可再编辑。

```json
{
  "name":"民事裁判理由练习",
  "deadline":"2030-06-20T10:00:00Z",
  "autoPublish":true,
  "items":[{"revisionId":"revision-1"}],
  "requestId":"create-1"
}
```

- `POST /exercises/{exerciseId}/close` 仅提前停止交卷。到期或关闭后不可再调整篇目。统计名单按入班时间过滤，截止、提前关闭和全部公布三者中最早的时间为界，之后入班不计入。
- `POST /exercise-items/{exerciseItemId}/publication` 手工公布一篇，发送 `{"requestId":"publish-a-1"}`。绑定该班该正文最新确认的答案版本，缺答案返回 422。公布后该篇停止提交，其余篇目仍可作答。练习只要已有公布记录即不可再编辑。
- `POST /exercises/{exerciseId}/publish` 保留整次公布入口，发送 requestId。仅公布已有答案且未公布的篇目。教师查看练习时，每篇 publicationStatus 为 MISSING_ANSWER、READY 或 PUBLISHED，全部有效篇目公布后整次 published 为 true。
- 勾选自动公布后，服务启动即检查逾期练习，随后每轮结束 30 秒后再查，可配置 legal.publication.delay-ms。提前关闭不改变自动公布时刻。缺答案的篇目下一轮继续检查。手工与自动发布共用班级行锁和条件更新，已绑定版本不会被覆盖。

## 作答与成绩

1. 班级成员通过 `GET /exercise-items` 查看本人各篇的状态及截止时间，再用 `GET /workspaces/exercise/{exerciseItemId}` 打开工作台。教师也可试做，记录与标准答案分开。
2. 作答和标准答案均在工作台路径后加 `/draft`，用 PUT 发送 expectedRev、[snapshot](annotation.md)、layout 和 requestId。保存成功得到新 draftRev。版本冲突返回 409。
3. `POST /exercise-items/{exerciseItemId}/submissions` 发送 draftRev 和 requestId。截止、提前结束或公布答案前可重交，返回 attemptNo。网络重试沿用同一 requestId，主动重新提交改用新值。
4. 学生通过 `GET /exercise-items/{exerciseItemId}/feedback` 查询本人状态。`GET /exercises/{exerciseId}/results/me` 按篇返回同样内容并附 exerciseItemId。只有本人已交且本篇已公布时才附带标准答案、最近一次提交和相似率。
5. 老师通过 `GET /exercises/{exerciseId}/statistics` 查完成情况和排名。全部有效篇目至少各交一次即为完成。只对全部交齐且各篇都已公布并有效评分的学生计算均分及排名。按各篇最后有效提交取算术平均，按展示前的精度排名，同分并列。教师试做不计入人数、均值和排名。

## 公布后补练

成绩页通过 GET /workspaces/retry/{exerciseItemId} 打开最近补练草稿。首次以本人最后一次正式交卷为起点。学生已交卷并且答案已公布时才开放，截止后仍可补练。保存使用同路径下的 PUT /draft，提交使用 POST /exercise-items/{exerciseItemId}/retries，字段沿用正式作答。回执中的 evaluation 给出相似率、算法版本和核对建议。

补练按 retry 独立编号。反馈接口单独返回最近一次补练结果和次数，正式分数、完成状态和班级排名始终取 exercise 记录。

## 联调验收

测试教师 teacher@test.local、学生 stu1@test.local 和 stu2@test.local 使用独立教学会话。下表列出反馈接口 data 字段。

| 交卷 | 公布 | 预期响应 |
|---|---|---|
| 否 | 否 | `{"submitted":false,"published":false}` |
| 否 | 是 | `{"submitted":false,"published":true}` |
| 是 | 否 | `{"submitted":true,"published":false}` |
| 是 | 是 | submitted、published 均为 true，含本人 submission、冻结 answer、attemptNo、similarity、feedback 和 version |

两篇均已公布时，小周只交 A，先得 40 再得 80，小林两篇均为 90，完成数 1/2，均分 90。若小周在公布前也交了 B 得 60，则完成数 2/2，小周成绩 70，班均 80。已公布后只能补练，补练不改变该次统计。

本机安装 MySQL 8、JDK 17、Maven、Node 和 Edge 后，在仓库根目录使用 PowerShell 运行以下命令。测试脚本创建独立临时库，真实 HTTP 用例将扫描间隔设为 500 毫秒。

```powershell
npm.cmd --prefix web ci
npm.cmd --prefix web run build
$env:LEGAL_TEST_HTTP='true'
$env:LEGAL_TEST_BROWSER='true'
$env:PLAYWRIGHT_CHANNEL='msedge'
pwsh -File server/scripts/test-formal-integration.ps1 -PlatformOnly
```
