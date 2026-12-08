# V1 初版验收矩阵

本页保留 12 月 8 日的基线数据。12 月 9 日独立审计及最终提交的验收状态见[最终验收报告](FINAL_ACCEPTANCE_REPORT.md)。

| 验收项 | 结论 | 证据与范围 |
|---|---|---|
| Java、Python、Vue | PASS | 3047698 的干净 CI 完成 Maven verify（7 项）、pytest（23 项）、Vue lint、2 项单测、类型检查和生产构建。 |
| Java 业务与 SSE | PASS | HTTP smoke 验证用户归属、只读预览、完成后读取历史、相同客户端 ID 的并发提交、冲突内容拒绝。 |
| 原生 PostgreSQL、pgvector、Redis | PASS | CI 从专属空库执行迁移、导入 20 张卡。动态验证 Redis 会话过期、写库失败回滚、依赖恢复及备份还原。 |
| RAG 固定集与独立集 | PASS_WITH_WARNINGS | 阈值 0.45。固定正例 30/30、盲测正例 12/12 排第一，5 个盲测负例中有 1 个过阈值。 |
| 桌面与移动视口 | PASS | 本机隔离浏览器通过一个连续场景，涵盖注册、倾诉、刷新、求助后展示来源、跨会话记忆、编辑、停用、删除、澄清、危机路由及退出。移动端在 390×800 视口执行交互。 |
| 百炼模型自动质量 | PASS | 北京 qwen-plus，62 个合成场景，普通路由 48/50，固定安全回复 12/12，非建议场景意外检索 0 次。 |
| 真实模型端到端 | PASS | 独立手动工作流经前端代理、Java、Agent 和 PostgreSQL 检查 SSE 完成事件、持久化正文和引用。 |
| 求职演示 | PASS_WITH_WARNINGS | 本机开发实例以模拟模型演示，真实模型的质量和传输另有 Actions 记录。 |
| 真实用户开放 | BLOCKED | 危机文案、语气与引用的人工复评、第三方许可及模型隐私条款尚待签核。 |

自动化记录按运行 SHA 查看。[工程 CI](https://github.com/zuiaiyenai/emotion-companion/actions/runs/48064282829) · [质量评测](https://github.com/zuiaiyenai/emotion-companion/actions/runs/48063519123) · [真实 SSE](https://github.com/zuiaiyenai/emotion-companion/actions/runs/48063526614) · [当前 PR 检查](https://github.com/zuiaiyenai/emotion-companion/pull/1/checks)
