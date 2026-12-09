# 五分钟求职演示

V1.2 演示从 15185 登录，先核对编辑框下方的「模拟模型（Mock）」。展示真实效果时打开专项报告中的百炼工作流，对照同一合成问题的 query、candidates、cited 与 answer。服务繁忙可展示浏览器记录的 503、Retry-After 和同客户端 ID 重试；真实突发压力的证据见 V1.1 报告。[V1.2 质量记录](V1_2_AGENT_QUALITY_REPORT.md) · [V1.2 模式与来源实拍](screenshots/rag-source-v12.png)

开场说明本机模式是 Mock + 真实 BGE/pgvector。真实 qwen-plus 的质量和带来源聊天另有 GitHub Actions 证据。使用合成账号和合成问题。

| 时间 | 操作与观察 | 讲解依据 |
|---|---|---|
| 0:00–0:45 | 打开演示页、注册，再用一句日常见闻开始聊天。 | Vue 同源代理至 Java，Spring Security 验证身份，Redis 保存限时会话。 |
| 0:45–1:35 | 说“明天答辩，我很紧张”。观察倾听回复和空来源区。 | Agent 的 assess 判断意图，倾诉绕过检索。 |
| 1:35–2:30 | 追问“开场前能做点什么？”。展开页面上的资料链接，核对回复编号。 | 短追问与上轮语境组成查询。BGE 和 pgvector 返回候选，服务只附已使用的卡。 |
| 2:30–3:30 | 确认保存“我喜欢简短的回应”，在新会话询问偏好；随后编辑、停用并重复询问。 | 每轮由 Java 按用户读取启用项。删除记忆影响后续读取，历史消息单独保留。 |
| 3:30–4:15 | 刷新恢复历史，对照断流截图。 | SSE 的 done 在完成事务之后发送，丢失终止事件时以数据库状态为准。 |
| 4:15–5:00 | 展示独立评测与 CI。展示新冻结集候选命中 33/40、百炼首次确认最终引用 34/40，并解释两次查询输入的差异。 | 区分候选相关度、最终引用和人工判断。压测数据来自合成用户及模拟模型。 |

[日常聊天](screenshots/casual.png) · [情绪倾诉](screenshots/listening.png) · [RAG 来源](screenshots/rag-source.png) · [跨会话记忆](screenshots/memory-in-chat.png) · [历史](screenshots/history.png) · [断流提示](screenshots/interrupted.png)

[登录](screenshots/login.png) · [注册](screenshots/register.png) · [记忆设置](screenshots/memory-settings.png) · [隐私说明](screenshots/privacy.png) · [移动端](screenshots/mobile.png)
