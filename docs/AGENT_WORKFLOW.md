# Agent 工作流

```mermaid
flowchart TD
    S([开始]) --> R{明确当前危机}
    R -->|是| F[固定安全支持]
    R -->|否| C[分类 当前消息与近期历史]
    C -->|异常或风险| F
    C -->|普通风险且明确自我照顾求助和有效查询| K[Top 3 检索与阈值过滤]
    C -->|聊天 / 倾诉 / 澄清或域外| G[生成简短回应]
    K --> G
    G --> V[缓冲并校验引用和链接]
    V --> J[返回 Java]
    F --> J
```

qwen-plus 使用一次结构化分类处理最近四条双角色消息，每条最多取末尾 400 字，输出 intent、emotion、risk、scope、use_history、need。意图和风险共同决定是否走固定支持。自我照顾的明确求助使用最多 96 字的公共查询；记忆不参与分类和检索。Mock 的普通短追问使用上一条用户消息，另支持接受助手感官练习的演示路径。

真实建议分支将候选正文与本轮请求交给模型选择编号或弃选。引导语最多摘取本轮原话 18 字；不合法摘录回到通用引导。编号不在候选、卡片不适用或检索失败时澄清，引用 URL 取自登记卡。普通生成可在提供方内部流式返回，Agent 缓冲全文、校验来源后输出一个正文 delta。Java 校验正文与终止帧后发 SSE，助手持久化成功后才发 done。浏览器按事件更新页面。[模型与选卡](../agent/companion_agent/model.py) · [Java 转发](../backend/src/main/java/com/emotioncompanion/ChatStreaming.java)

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
