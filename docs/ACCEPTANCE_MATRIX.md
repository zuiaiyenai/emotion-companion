# 验收矩阵

|项目|状态|最近证据|
|---|---|---|
|基线三端构建、原生 PostgreSQL/Redis 模拟模型 smoke|PASS|基线 CI 48032558052|
|20 张卡和固定集|PASS|基线 pytest 数据完整性检查|
|原生 pgvector + BGE 排名|NOT_VERIFIED|旧测试使用 PGlite|
|浏览器与异常恢复|NOT_VERIFIED|需运行 E2E|
|百炼真实模型|BLOCKED|未配置密钥|
|人工危机审核与公开服务上线|BLOCKED|尚无人工签核|
