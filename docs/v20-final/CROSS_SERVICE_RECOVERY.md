# 完整重启恢复验证

**PASS（隔离栈，Mock 推理）**。2026-12-12 使用新建 PostgreSQL 16 + pgvector、Redis、真实 Spring Boot、FastAPI。合成账号和新建目录。未连接开发数据库，未变更既有用户。脚本仅停止自己创建的进程。[本地复现脚本](../../harness/evidence/career-final/lab_snapshot.py)。

| 动作 | 实测结果 |
|---|---|
| 载入数据 | 注册登录，保存小禾、bright、listen，应用合成风格，保存两条记忆后删除其一。新建聊天，校验 accepted → delta → done，经提案和确认创建未来约定。 |
| 仅停 Java | Agent /health 可用。重启 Java 后核对用户、伙伴、选卡与特征、剩余记忆、完整历史、pending 约定。已注销的第二个测试账号旧设备仍 401。同消息编号重发得到 duplicate_turn。 |
| 仅停 Agent | Java 业务读取可用。发起聊天得到 error 且无 done。恢复 Agent 后新回合收到 done。 |
| 仅停 PostgreSQL | Java 存活，readiness 返回 503。重启同一数据目录，原连接池恢复，readiness 返回 200，业务快照一致。 |
| Redis 重建 | 新空目录启动，旧会话 401，重新登录恢复全部业务快照。未声称临时草稿或计数器能恢复。 |
| 全部停机再启动 | 停 Java、Agent、Redis、PostgreSQL 后冷启动。两个 Java 共享数据库及缓存。原 pending 仍在，被注销账号行不存在，旧会话 401。 |
| 到期与双实例恢复 | 仅将专用库的一条合成约定时间推进至到期，扫描间隔 1 秒。两实例在线，attempts=1，completed，执行表关联消息和独立 turn 消息计数各 1。多次扫描后重启两个实例再查仍为 1。 |
| 前端 | 同版本另一个隔离栈的 Chrome 用例验证刷新历史和 SSE 重试，未在停库瞬间保持同一浏览器请求。 |

## 失败保留及边界

- tmpd66_5x1q 和 tmp_gt2jen2 首轮管理端口与业务端口不一致，后者 9091 端口冲突。显式绑定同实例端口解决。
- tmpv4wofnw4 停库时探针 4 秒先超时，Hikari 实测等待约 4002 ms。改探针等待至 15 秒，仍要求收到明确 503，未改服务超时。
- tmpqlzlnyr9 证明正式入口的普通 Mock 在生成回访时返回 503，符合 test_followup.py。演示仅通过 scripts/closing_lab.py 注入固定 progress 选择，仍由实际 followup.generate、render、Java 调度与事务投递。不能证明供应商输出、任意崩溃时只调用一次或跨机容灾。
- 本地脚本快照依赖本机 D:/java21、D:/redis、.artifacts/pg16-vector、已构建 jar 和项目虚拟环境。只在本机从根目录执行，使用正常 Python 断言，禁止 -O。日志与临时库不进 Git。
