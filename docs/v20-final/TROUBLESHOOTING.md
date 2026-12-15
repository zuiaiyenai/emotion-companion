# 现场排障顺序

优先在演示终端检查本轮实例与端口。不要清库、清 Redis、重置账本、停止陌生进程或复制带凭据的原始请求。

| 现象 | 如何区分和恢复 |
|---|---|
| Java 起不来 | 先核对 java -version、mvn -v 都是 21。查端口占用，管理端口意外指向 9091 时显式指定与本实例 HTTP 同端口。此问题在首次并行测试中复现。 |
| PostgreSQL 连接或迁移失败 | 核对 JDBC 端口、库名、账号、pgvector、knowledge schema 及迁移记录。检查 pg_ctl status。连接池获取超时 4 秒，停库探针给 15 秒，区分明确 503 和客户端先超时。不要编辑已执行的迁移。 |
| Redis 连接失败或 401 | 核对同一环境的 host、端口与密码。恢复 readiness 后重新登录并重新取 CSRF。旧登录态、临时导入和验证码不可依赖。 |
| Agent 无法启动 | 在 agent 目录用项目虚拟环境，检查 AGENT_TOKEN 是否非空、AGENT_PROVIDER 是否为 mock。Java 内部 401 查两端令牌一致性。/health 返回 200 不证明模型可用。 |
| DeepSeek 超时 | 停止新增付费请求，保留原请求、用量和预留。未确认费用保持 UNKNOWN。不可通过新建账本、切换密钥或补发解除冻结。 |
| SSE 中断 | 在网络面板查 turns 事件。accepted 后无 done 先查历史和回合状态，等刷新恢复，再决定是否重试。遇 duplicate_turn 查原回合，message_id_conflict 不复用编号。未完成回合可能等到截止后的扫描才释放。 |
| 记忆未出现 | 核实同一账号、确认保存、类别和总开关、停用状态、当轮相关性。删除后新会话复核。公开引用缺失另查 RAG_ENABLED、BGE 路径、索引和只读权限。 |
| 约定未触达 | 先看是否已确认、开关、时区、静默期和日限额。再看 status、next_attempt_at、lease_until、attempts、执行表。默认 Mock 的回访生成返回 503，现场用专用离线入口。不要手改生产时间。 |
| 页面无法访问 | 先查 WEB_URL 和 Vite BACKEND_URL，改完重启 Vite。全程统一用 127.0.0.1，避免 localhost 的 Cookie 混用。仅 CSS 或脚本旧时重新 build 并刷新。 |
| 风格分析或五组预览失败 | 这两项要求 DeepSeek。离线只演示合成卡编辑、应用、暂停和删除，不打开付费开关。 |
