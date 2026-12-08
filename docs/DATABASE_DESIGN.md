# 数据库设计

```mermaid
erDiagram
    APP_USER ||--o{ CONVERSATION : owns
    APP_USER ||--o{ USER_MEMORY : confirms
    CONVERSATION ||--o{ CHAT_TURN : contains
    CHAT_TURN ||--o{ CHAT_MESSAGE : produces
    CHAT_MESSAGE o|--o{ USER_MEMORY : sources
    CHAT_MESSAGE {
        text sources_json
    }
    CARD {
        varchar id PK
        vector embedding
    }
```

V1 迁移保存账号、会话、轮次、消息、已确认记忆及 knowledge.card。向量为 512 维。每个角色每轮最多一条消息；消息内保留当时实际引用的标题、编号和来源 URL 快照。快照与知识卡独立，便于保留历史展示。查询按用户归属连接，数据库唯一约束与行锁共同约束并发。会话删除会级联删除消息、轮次及来源于它们的记忆。原 V1 文件保持原样。
