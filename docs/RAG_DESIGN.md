# 知识检索

```mermaid
flowchart LR
    WHO[WHO 与 NIMH] --> C[20 张带许可知识卡]
    C --> E[本地 BGE passage_embed]
    E --> PG[(knowledge.card / vector512)]
    Q[求助与近期上下文] --> EQ[BGE query_embed]
    EQ --> S[精确余弦距离排序]
    PG --> S
    S --> T[Top 3 / 阈值]
    T --> V[生成与校验]
    V --> U[展示实际用到的来源]
```

离线任务按稳定的卡片 ID upsert 正文、来源、许可和向量。模型文件经散列校验。20 张卡使用精确查询，避免维护近似索引。会话记忆不写入公共知识库。评测材料见 [检索实测](RAG_EVALUATION_REPORT.md)。
