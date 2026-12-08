# 工程参考

心语 README 描述 React/FastAPI、长期记忆与 RAG。上游 LICENSE 为 MIT。阅读其 RAG 分块策略选择器后，伴语采用人工编写的短卡作为可引用单元，首版无需通用文档切块。[心语](https://github.com/congde/emotional_chat)

Giftia 的 LICENSE 为 GNU Affero General Public License v3；其 emotion_graph 包含对话节点、记忆检索和流式工作流。本项目借鉴条件分支思想，独立实现 assess → retrieve/reply，不移植上游源码、提示词、角色资料或数据。[Giftia](https://github.com/wenbo-zhang1/giftia/blob/main/backend/emotion_graph.py)

本机售后系统提供 Java 负责写事务、Python 接收授权上下文的职责划分参考。项目中的回归问题均为合成文本。公共知识许可逐卡记录，改编说明见 [来源声明](../agent/knowledge/NOTICE.md)。
