# 基线审计

起点 `6e89e29`，默认分支 `feat/emotion-companion-v1`。2026-12-08 检查两次提交，分别 46、47 个文件。常见令牌、私钥和私有数据路径扫描无命中。Compose、Java、Python 带有演示口令。JDK 21、Python 3.12、Maven 与 Node 可用。本地当前 PATH 无 Docker，Linux Actions 可运行独立 Compose。未发现已配置的百炼密钥。

|功能|基线状态|依据|
|---|---|---|
|会话归属、CSRF、认证、消息写入、SSE、记忆|IMPLEMENTED|既有 HTTP smoke 与数据库事务代码|
|会话重命名、历史分页、记忆数量上限|MISSING|控制器及 mapper 缺少接口或约束|
|意图与危机路由|PARTIAL|分类异常退回普通生成，引用先发送后过滤|
|RAG|PARTIAL|20 张卡、30 题，固定集只打印 Recall@3|
|状态恢复|PARTIAL|60 秒截止，定时标记失败|
|运维、浏览器、备份|NOT_VERIFIED|既有 CI 未验证浏览器、备份恢复及完整部署|
|真实模型、人工审核|NOT_VERIFIED|当前缺凭据及审核记录|

上一版 CI 已运行 Java、Python、Vue 与模拟 Agent 的 PostgreSQL/Redis smoke。旧记录中的 30/30 来自 PGlite。
