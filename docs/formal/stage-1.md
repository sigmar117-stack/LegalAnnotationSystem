# 正式任务配置与指派 阶段1交付

分支：`feat/formal-tasks`。

## 已实现

| 交付 | 位置 |
| --- | --- |
| 任务、篇目、指派聚合及状态规则 | `server/src/main/java/cn/edu/nju/legal/formal/FormalTask.java` |
| 创建、启动、查询、改派、期限、未交接指派及请求重放 | `FormalTaskService.java`、`FormalPlatformAccess.java`、`FormalTaskStore.java` |
| 持久化实现与 MyBatis 映射 | `MyBatisFormalTaskStore.java`、`FormalTaskMapper.java`、`server/src/main/resources/mapper/formal/FormalTaskMapper.xml` |
| HTTP 接口及分页 | `FormalTaskController.java` |
| 正式任务建表脚本 | `server/sql/03-formal.sql` |
| JDK 独立验收与复现命令 | `server/src/test/java/cn/edu/nju/legal/formal/FormalTaskServiceTest.java`、`server/scripts/test-formal-stage1.ps1` |

角色、文书及指南的判断由 `FormalPlatformAccess` 委托共享模块。服务通过任务行锁、请求收据锁和事务边界管理变更。改派只改变当前资格，原指派及稿件引用继续有效以供历史追溯。正式任务阶段由独立人数及收稿进度计算，定稿篇目不会因其他篇目改派而解锁。

## 独立验证

在 Windows 仓库根目录、配置好 JDK 17 或更高版本后执行：

```powershell
.\server\scripts\test-formal-stage1.ps1
```

该命令编译正式业务核心及 MyBatis 适配器的 Java 源码并运行15项确定性场景。测试使用内存依赖替身，覆盖创建启动、双人门槛、跨团体权限、本人待办、截止继承、历史改派、定稿锁定、请求重放及参数冲突、故障回滚、角色或正文变化与错误输入。临时 class 文件在结束后清理。它不依赖队友尚未建好的 `pom.xml`。

扩展验证可为脚本提供已解析的 Java 依赖 classpath：

```powershell
.\server\scripts\test-formal-stage1.ps1 -DependencyClasspath $classpath
```

本次实际使用 JDK 17.0.18、临时 Spring Web MVC/Test 6.2.12、MyBatis 3.5.19、Jackson 2.18.4（含 JSR-310）、Jakarta Servlet API 6.0.0 和 Hamcrest 3.0 完成验证。版本仅用于独立检查，共享工程仍由团队确定实际依赖。

| 检查 | 结果 |
| --- | --- |
| 所有正式任务 Java 源码编译 | 通过 |
| 服务层15项独立场景 | 全部通过，使用内存依赖替身 |
| Spring MockMvc | 通过，验证5条业务路由的请求解析、成功回执、重放、分页、权限拒绝及改派；使用测试会话、测试数据库替身及模拟公共异常处理 |
| MyBatis XML | 通过，16条映射均经真实 MyBatis 解析，并检查任务新增参数及任务锁 SQL |
| 真实 MySQL 建表及事务、平台上下文启动 | 未执行，等待共享工程、账号、文书和指南接口 |

## 公共工程对接检查

以下内容为公共工程合入后的明确接线与验收任务。

1. 将 `FormalPlatformAccess` 接入真实会话域、团体身份、文书版本、指南版本和公共审计。最高管理身份按平台授权映射到 ADMIN。`FormalTaskController.FormalSessionActor` 从正式域服务端会话取得用户标识，禁止从请求体或 URL 指定 actorId。
2. 由平台配置注册 `FormalTaskMapper`，加载 `mapper/formal/FormalTaskMapper.xml`。为 `MyBatisFormalTaskStore.TransactionRunner` 提供 Spring 事务实现，写入隔离级别按 V2.4 使用 READ COMMITTED，确保取得任务锁后读取当前指派。所有 mapper 调用及成功审计须参与同一事务。`ReceiptCodec` 用共享 JSON 配置序列化/反序列化 `FormalTask` 完整响应，需支持 Java Instant、record 和枚举。HTTP 时间应输出 ISO 8601 字符串。
3. 注册 `FormalTaskService`（依赖 store、platform、Clock）和 HTTP 组件，并由公共异常处理将 `FormalProblem` 的 status/code 映射到统一响应。对 DTO 输入执行公共格式校验。共享 MyBatis 与 Spring 依赖版本以项目实际 Maven 工程为准。
4. 对齐 01/02 号 SQL 的平台主键及外键类型。阶段1脚本内部外键、唯一约束已定义；团体、成员、正文及指南的外部引用待确认后补全或以平台授权联接校验。JDBC 时区固定 UTC。
5. 在真实 MySQL 上执行建表和 Mapper 往返，验证重复创建请求、同时改派、失效成员、原请求重放及数据库回滚。使用真实 HTTP 测 F01–F05 与改派、权限、分页、收据场景，核对错误体和无权请求内容。确认通过后再提出阶段1合并评审。

本阶段的正式任务业务源码及接口可供其他模块对接。HTTP 适配器和数据库映射已经过独立检查，待接入共享平台后完成真实 MySQL / HTTP 集成验证。
