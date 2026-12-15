# 系统架构

## V1.2 对话与可观测性

登录后的 Vue 读取 Java 的 /api/agent/mode；Java 使用内部认证查询 Agent，仅向浏览器返回 mock、qwen 或 unknown。FastAPI 的内部指标保留聚合计数和耗时。分类器同时生成语义范围与短查询；只有普通风险、自我照顾求助且查询有效时才进入知识检索。建议正文取自登记卡。用户表、会话、消息、记忆仍由 Java 持有。[分类契约](../agent/companion_agent/schema.py) · [图路由](../agent/companion_agent/workflow.py)

```mermaid
flowchart LR
    Browser[Vue 浏览器] -->|Cookie / CSRF / HTTP| Java[Spring Boot]
    Java -->|会话与限流| Redis
    Java -->|事务 / MyBatis| PG[(PostgreSQL)]
    Java -->|Bearer / JSON / NDJSON| Agent[FastAPI + LangGraph]
    Agent -->|受限角色 / pgvector| Cards[(公共知识卡)]
    Agent -->|启用真实模式| Qwen[北京百炼 qwen-plus]
    Java -->|SSE| Browser
```

只有 Java 校验并写入业务数据。Python 收到的历史记录与记忆按本轮授权组装。知识导入用单独的写连接；对话运行时只读知识 schema。模拟生成、外部模型及检索可分别验收。

```mermaid
sequenceDiagram
    actor U as 浏览器
    participant J as Spring Security
    participant PG as PostgreSQL
    participant R as Redis
    U->>J: GET /api/auth/csrf
    U->>J: POST 表单与 CSRF
    J->>R: 登录尝试计数和 TTL
    J->>PG: 按用户名查 BCrypt 摘要
    J->>R: 成功后保存 Session
    J-->>U: HttpOnly 会话 Cookie
```

```mermaid
sequenceDiagram
    participant U as 浏览器
    participant J as Java
    participant DB as PostgreSQL
    participant A as Agent
    U->>J: POST 请求与 clientMessageId
    J->>DB: 事务锁会话并插入用户消息
    DB-->>J: 提交
    J-->>U: accepted
    J->>A: HTTP 请求生成
    A-->>J: 校验后 delta 与最终结果
    J-->>U: delta
    J->>DB: 完成轮次并插入助手消息
    DB-->>J: 提交成功
    J-->>U: done
```

```mermaid
stateDiagram-v2
    [*] --> generating: 事务受理
    generating --> completed: 完整回复提交
    generating --> failed: 超时或异常
    completed --> [*]
    failed --> [*]
```

客户端停止接收只中断当前读取；以服务端持久状态为准。相同客户端 ID 只对应一次逻辑提交。

## 审计确认的边界

~~~mermaid
sequenceDiagram
    participant A as FastAPI
    participant J as Java AgentClient
    participant S as ChatStore
    participant U as Vue
    A->>J: 内部 NDJSON 正文与终止记录
    J->>J: 比对两份正文、回复模式、引用编号与 URL
    J-->>U: 已通过结构校验的 delta
    J->>S: 完成事务，保存助手消息
    alt 事务提交成功
        J-->>U: done
    else 写入失败
        J-->>U: error
    end
~~~

Java 数据连接可分为迁移账号与业务账号，Python 检索连接只读 knowledge schema。数据库行锁承担会话内串行受理，部分唯一索引再次限制活动轮次。线程池并行度为 8，另有 8 个排队位置，饱和时返回 503；客户端可以从历史确认各轮状态。[事务实现](../backend/src/main/java/com/emotioncompanion/ChatStore.java) · [线程池与 SSE](../backend/src/main/java/com/emotioncompanion/ChatStreaming.java)
