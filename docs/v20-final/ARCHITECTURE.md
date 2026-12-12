# 伴语 V2.0 架构与一次聊天的路径

```mermaid
flowchart LR
  V[Vue 3 + Vite] -->|同源 HTTP /api| J[Spring Boot MVC]
  J -->|SSE| V
  J -->|Session 限流 导入草稿| R[(Redis)]
  J -->|MyBatis 映射与 JdbcTemplate| P[(PostgreSQL)]
  J -->|Bearer + JSON| A[FastAPI]
  A -->|NDJSON| J
  A --> G[LangGraph]
  G --> M[MockModel]
  G -. 授权后才可使用 .-> D[DeepSeek]
  G -. 公开自助建议检索 .-> B[本地 BGE]
  B -->|只读 knowledge.card| P
  S[Java FollowupScheduler] -->|认领及投递事务| P
  S -->|生成回访| A
```

## 聊天

1. Vue 的 [api.ts](../../web/src/api.ts) 用同源 Cookie。写请求先取 CSRF，POST turns 携带 clientMessageId。服务端从 Principal 获取账号 ID。登录由 Spring Security 处理，前端没有自管 JWT。
2. [ChatStore](../../backend/src/main/java/com/emotioncompanion/ChatStore.java) 锁用户与会话，检查相同编号和进行中的回合。读取最近上下文、伙伴资料、启用记忆候选和当前风格。明确遗忘可由 Java 在本地处理。普通回合先落用户消息，提交后才允许等待中的任务调用模型。
3. [Workflow](../../agent/companion_agent/workflow.py) 的 assess 判断风险与意图。明确危险走本地安全判断。普通建议在条件符合时经 retrieve 再 reply，其他路径直接 reply。个人记忆与公开知识分开处理。检索异常记类型并退回空卡片，不伪造来源。模型不直接写用户表。
4. [AgentClient](../../backend/src/main/java/com/emotioncompanion/AgentClient.java) 解析上游 NDJSON，校验文本、模式、来源及候选记忆。Java 向前端发送 accepted、完整文本 delta、提交后的 done。失败进入 error 或连接关闭。客户端按会话历史核对，不能根据接收了 delta 推断落库。
5. 排队与上游读流共享 58 秒。Python 分类 21 秒、首块 20 秒、生成 26 秒、工作流 54 秒是嵌套上限，不能相加。数据库锁等待和客户端网络写不会因这个数值自动得到硬上限。

## 回访与权限

[FollowupStore](../../backend/src/main/java/com/emotioncompanion/FollowupStore.java) 先在短事务中检查账号、设置、会话与到期条件并创建租约。事务外生成回访。另一个事务重新核对租约、静默时段和限额，再提交消息、执行记录与状态。停机可导致延迟或重复生成尝试，持久化投递有唯一约束。

[本地演示入口](../../scripts/closing_lab.py) 使用内置 Mock 聊天及固定回访选择。正式入口未替换。真实模型、知识检索和调度三者能独立验证，不能相互替代。
