# 系统架构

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
