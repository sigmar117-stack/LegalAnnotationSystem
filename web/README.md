# 法律论证标注与教学支持系统前端

使用 Vue 3、Vue Router 和 Vite。原有静态原型保留在仓库的 `prototype/`。

在仓库根目录运行以下命令。推荐 Node.js 22.12+ 或 24。

```sh
npm --prefix web ci
npm --prefix web run dev
```

打开终端显示的本地地址。首页选择标注系统或教学系统，分别进入 `/#/formal` 和 `/#/teaching`。两者共用登录表单，正式标注另有注册申请。登录后可以选择已有团体或班级并查看当前身份。正式流程目前到组织选择为止。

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

业务失败使用对应的 HTTP 错误状态和 `{ "ok": false, "message": "邮箱或密码错误" }`。开发联调时如字段有调整，统一在 `src/api/session.js` 对接。

## 检查与构建

```sh
npm --prefix web test
npm --prefix web run build
```

接口测试使用 Node 内置测试工具模拟 HTTP 响应。生产构建在 `web/dist/`，部署时由同一站点提供静态文件与 `/api`。
