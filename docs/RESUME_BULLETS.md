# 求职描述

- 为中文文字陪伴场景实现 Vue、Spring Boot、FastAPI 三端聊天链路。Java 用会话行锁、幂等键与分段事务协调模型调用，SSE 完成事件在数据库提交后发送。通过注册、历史恢复、跨用户隔离与重复提交的合成链路验收。
- 针对倾诉和求建议的不同需求，使用 LangGraph 条件分支，整理 20 张有来源的中文知识卡，用本地 BGE 和原生 pgvector 实现按需检索。在固定 30 题上，预期卡片全部进入前三；另有 12 道正例和 5 道无关问题的独立检验，1 道无关问题误召回。
- 使用 GitHub Actions 启动 PostgreSQL、Redis 和模拟 Agent，并在 Playwright 浏览器验证注册、对话、改名、记忆与刷新。62 个合成路由场景用于回归。演示时应说明模型提供方、试题规模与仍待人工审核的内容。

参考产品和开源工作流分别见 [工程参考](REFERENCE_PROJECTS.md)；检索数据见 [原生评测](RAG_EVALUATION_REPORT.md)。
