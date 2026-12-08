# V1 交付与验收

公开仓库为 zuiaiyenai/emotion-companion，开发验收位于草稿 PR #1。默认分支的可见性与公开部署是独立事项。[草稿 PR](https://github.com/zuiaiyenai/emotion-companion/pull/1)

已实测本地 HTTP 与浏览器链路、7 项 Java 基线测试、16 项 Python 测试、2 项前端单测及 lint/build。模拟场景 50/50 普通和 12/12 危机样例走到预期路由。原生 pgvector 固定 30/30、盲测正例 12/12，负例误召回 1/5。CI 证据对应 SHA 与分阶段限制见 [验收矩阵](ACCEPTANCE_MATRIX.md)。

实际演示流程、服务地址和 IDE 入口见 [部署](DEPLOYMENT.md) 与 [五分钟演示](DEMO_SCRIPT.md)。浏览器测试用隔离环境、合成账号；本地便携 PostgreSQL 跑业务迁移，完整 pgvector 迁移及检索在 GitHub Actions 跑。

真实模型质量、人审危机回复、许可与模型数据保留审核仍有外部条件。模型账号未配置时，默认使用明确的 mock provider；手动真实工作流要求 DASHSCOPE_API_KEY。发布结论在本轮最终答复中按最新提交列示。
