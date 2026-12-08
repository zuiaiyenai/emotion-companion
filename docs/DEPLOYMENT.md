# Windows 和容器部署

```mermaid
flowchart LR
    B[浏览器] --> W[本机 Vue / nginx]
    W --> J[Java]
    J --> A[FastAPI]
    J --> R[(Redis)]
    J --> P[(PostgreSQL)]
    A --> P
```

在仓库根目录运行。准备 JDK 21、Maven、Python 3.12、Node 22.13+、Docker Compose。先执行 `. ./scripts/setup.ps1`。初次生成的 .env 仅供本机。已占用端口的旧实例请使用独立端口和相匹配的应用环境。

- 使用 IDE 时，`docker compose up -d --wait` 后在 IDEA 打开 backend/pom.xml，配置上面终端加载的环境；在 PyCharm 打开 agent，解释器用项目 .venv，运行 uvicorn 模块。前端执行 `npm --prefix web ci` 和 `npm --prefix web run dev`。
- 使用统一脚本时，在空闲的默认端口运行 `./scripts/start-dev.ps1`，访问 http://127.0.0.1:5173 。`./scripts/stop-dev.ps1` 按记录的进程身份停止应用。
- 使用完整容器方案时，执行 `docker compose -f compose.yaml -f compose.app.yaml up -d --build`。nginx 在本机 5173 提供静态页面和同源 /api 代理。
- PostgreSQL、Redis 默认本机端口分别为 55432、56379；IDE 模式 Agent、Java 分别为 8010、8080。容器模式 Java 和 Agent 仅在项目网络内可达。
- 启用 RAG 时先完成 Flyway 迁移，再运行 `./scripts/seed-knowledge.ps1`，设置 RAG_ENABLED=true 并启动 Agent。先导入再开启检索。通过 EMBEDDING_MODEL_PATH 可指定已有 ONNX 目录。
- 百炼区域为北京，在本机启动 Agent 前设置 AGENT_PROVIDER=qwen 与 DASHSCOPE_API_KEY。真实评测使用合成对话，产生模型费用。请通过密钥管理界面配置，不记录到脚本或追踪日志。
- 本版使用 Spring Boot 4 的 `spring.session.data.redis.namespace` 将登录态保存在 `companion:sessions`。从使用旧属性的版本升级后，原登录态自然到期，用户重新登录即可。
- 连接错库时核对进程中的 SPRING_DATASOURCE_* 和 DATABASE_URL，端口不符时核对 SERVER_PORT。登录失败先检查 Redis 密码、Cookie 与 CSRF；Agent 拒绝时核对两端 AGENT_TOKEN。
