# Agent 工作流

```mermaid
flowchart TD
    S([开始]) --> R{明确当前危机}
    R -->|是| F[固定安全支持]
    R -->|否| C[分类 当前消息与近期历史]
    C -->|异常或风险| F
    C -->|具体求助| K[Top 3 检索与阈值过滤]
    C -->|聊天 / 倾诉 / 澄清| G[生成简短回应]
    K --> G
    G --> V[缓冲并校验引用和链接]
    V --> J[返回 Java]
    F --> J
```

问「明天答辩，我很紧张」时先听，追问「上台前一分钟能做点什么」时把最近用户话语与短问题拼接检索。分类器只决定语气与路径。明确危机优先，分类异常走固定支持，所有固定文案待人工审核。

```mermaid
sequenceDiagram
    actor U as 用户
    participant J as Java
    participant DB as PostgreSQL
    participant A as Agent
    U->>J: 明确保存偏好
    J->>DB: 校验消息来源与用户归属并写入
    U->>J: 在新会话发消息
    J->>DB: 读取本用户最新启用项
    J->>A: 传入本轮上下文
    U->>J: 停用或删除
    J->>DB: 更新
    Note over J,A: 下一轮重新查询
```
