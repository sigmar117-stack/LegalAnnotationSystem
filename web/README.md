# 法律论证标注与教学支持系统前端

使用 Vue 3、Vue Router 和 Vite。原有静态原型保留在仓库的 `prototype/`。

在仓库根目录运行以下命令。推荐 Node.js 22.12+ 或 24。

```sh
npm --prefix web ci
npm --prefix web run dev
```

打开终端显示的本地地址。首页选择标注系统或教学系统，分别进入 `/#/formal` 和 `/#/teaching`。两者共用登录表单，正式标注另有注册申请。登录后可创建、加入或切换组织。路由使用组织号、页面和工作对象编号，例如 `/#/formal?org=G2&page=assignments&work=A1`。刷新时先恢复会话，页面按当前组织身份展示，后端仍需逐次校验访问权限。

## 工作台

在开发环境打开 `/#/demo/workbench` 可操作与正式流程共用的编辑器。示例用模拟文书，不请求会话、不写服务器。离开页面会重置。下载的 JSON 是工作台调试数据，位置是全文 UTF-16 下标，并非码点交换文件。

- 在原文中划选文字，按 1 至 6 快速标注。用“切分建议”挑选未标整句，可手动改起止范围。按 J、K 切换要素。点击要素可以重标、合并、删除并处理受影响的关系。
- 输入 `A(P3,S(P1,P2))` 或选择关系类型后按 Shift 从起点拖到终点。Ctrl 或 Command 点击多个节点，按图下方链接建关系。拖空白可平移。点击图元定位到要素或关系。
- 登录后的任务工作台按服务端动作启用保存、提交。修改后约 800 ms 自动保存。出现版本冲突时保留本地稿，查看新稿后由本人决定是否放弃本地修改。服务端提交成功后当前页只读，学生重交需重新打开并获得可提交动作。

## 交互示例

启动开发服务器后，点击工作区的“查看交互示例”，或打开 `/#/demo`。示例不依赖后端，使用 8 份模拟裁判理由。修改只在当前示例页面保留，刷新或离开示例后重置。默认生产构建不包含示例路由和数据。

- 按 `/` 搜索任务，输入 `#28` 进入承揽合同案。已提交任务只读。
- 在同一段内划选文字，按 `1` 至 `6` 标注常用命题类型。点击已标文字可修改或删除，按 `Esc` 取消。用 `J` 和 `K` 切换段落。
- 第 28 号任务展示组合支持关系。点击图中命题可定位正文。导出 JSON 中的起止位置按换行连接后的正文计算，使用 JavaScript 字符串下标，左闭右开。
- 此处仅演示命题标注与一条预置关系的联动，尚未提供非命题标注、关系编辑或实际提交。

需要在本机预览构建产物时，依次运行 `npm --prefix web run build -- --mode showcase`、`npm --prefix web run preview`。

## 联调约定

开发服务器将 `/api` 转发到 `http://localhost:8080`。后端还未合入，以下为前端拟用的会话接口。服务未启动时，登录页提示服务不可用。页面不使用原型的演示账号和本地数据。

路径前缀为 `/api/formal` 或 `/api/teaching`，浏览器使用同源会话 Cookie。

- `POST /sessions` 提交 `{ email, password }`，返回当前用户。
- `GET /sessions/current` 刷新后恢复当前用户。未登录时返回 401。
- `DELETE /sessions/current` 退出，成功可返回 204。
- 仅正式标注支持 `POST /registrations`，提交 `{ name, email, unit }`，成功表示已受理。

登录和恢复会话的响应示例

```json
{
  "ok": true,
  "data": {
    "name": "甲",
    "organizations": [
      { "id": "G1", "name": "一组", "roles": ["标注员"] }
    ]
  }
}
```

### 待后端核对

按 V2.2 说明书接入的请求集中在 `src/api/` 和 `src/organization/`。以下字段为当前前端使用的联调样例，尚未与真实服务核对。

- 组织身份采用中文名称。正式侧为最高管理、管理员、标注员、裁定员，教学侧为老师、学生。创建组织提交 `{name}`，申请入团和加入班级分别提交 `{inviteCode}`、`{classCode}`。成功后重新取当前会话。
- 列表返回数组。成员提供 accountId、name、roles。文书提供 documentId、revisionId、title、kind。预览返回 previewId、text、reasonStart、reasonEnd，上传文件字段为 file。任务启动由 canStart 控制。
- 在团体或班级路径后追加 `/workspaces/{kind}/{workId}`。annotation 用 assignmentId，review 用 taskItemId，answer 用 revisionId，exercise 用 exerciseItemId。工作台示例响应如下。

```json
{
  "ok":true,
  "data":{
    "title":"样本文书", "text":"甲已交货。乙应付款。", "reasonStart":0, "reasonEnd":10,
    "draftRev":0, "layout":{}, "allowedActions":["saveDraft","submit"],
    "snapshot":{"scopeId":"G2","revisionId":"V1","guideVersion":"v1.2","elements":[],"relations":[]}
  }
}
```

- 草稿 PUT 到工作台下的 `/draft`。写入包含 expectedRev、requestId、snapshot、layout。裁定稿另带 sourceSetRev 和 sources，保存返回 reviewRev。其他稿件保存返回 draftRev。提交路径见 `src/api/workspace.js`。
- 待核实的列表路径含团体的 `/reviews?status=pending`、`/reviews?status=final` 和班级的 `/exercise-items`。学生反馈在 submitted 和 published 都为真时展示 answer、submission 两份只读工作台数据及 similarity。教师统计字段暂用 completedCount、totalCount、average、completed、incomplete 和 ranking。分数及排名均由服务端计算。
- 尚未完成多人分步复核、候选稿采纳、成员审批与身份维护、定稿组合包生成和练习变更等流程。正式导出记录下载与工作台临时 SVG 下载是两个入口。

业务失败使用对应的 HTTP 错误状态和 `{ "ok": false, "message": "邮箱或密码错误" }`。开发联调时如字段有调整，统一在 `src/api/session.js` 对接。

## 检查与构建

```sh
npm --prefix web test
npm --prefix web run build
```

接口测试使用 Node 内置测试工具模拟 HTTP 响应。生产构建在 `web/dist/`，部署时由同一站点提供静态文件与 `/api`。
