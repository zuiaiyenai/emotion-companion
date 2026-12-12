# API 契约

所有业务接口同源。修改请求先获取 CSRF token，并按响应中的 headerName 回传；登录为表单，其余请求主要为 JSON。

|方法和路径|输入／用途|响应|
|---|---|---|
|GET /api/auth/csrf|获取防伪令牌|token、headerName|
|POST /api/auth/captcha|同会话 CSRF；返回算术题 question，换题后旧题失效，有效期两分钟|200|
|POST /api/auth/register|username（3–40 位，支持汉字）、password（7–72 位，英文和数字均必需）、confirmPassword、captchaAnswer|201|
|POST /api/auth/login、/api/auth/logout|表单登录／退出|204|
|GET /api/auth/me|恢复登录|用户资料或 401|
|GET、POST /api/conversations|列出最近会话／创建|列表／201|
|PUT、DELETE /api/conversations/{id}|title／删除|对象／204|
|GET /api/conversations/{id}/messages|limit 1–200，offset 从最新往回计|页内按对话顺序|
|POST /api/conversations/{id}/preview|text|只读返回 text、mode、sources|
|POST /api/conversations/{id}/turns|text、16–64 位 clientMessageId|SSE|
|GET /api/conversations/{id}/turns/{turn}|轮次状态|generating、completed 或 failed|
|GET、POST /api/memories|列出／确认保存 text 和可选 sourceMessageId|列表／201|
|PUT、DELETE /api/memories/{id}|更新 text 和 enabled／删除|对象／204|

相同 ID 与相同正文重复发送返回 409 duplicate_turn；内容冲突返回 message_id_conflict。不同用户尝试访问有效资源收到 404。SSE 中的 accepted 含轮次 ID；最终成功由 done 表示。Agent 内部使用服务令牌，preview 返回 JSON，stream 返回 NDJSON。

V1.1 聊天执行池饱和时，受理前返回 HTTP 503，JSON 的 code 为 `agent_busy`，响应头为 `Retry-After: 2`。前端保留草稿，冷却后手动重试同一内容时复用原 clientMessageId。已受理的流通过轮次和持久化历史核对结果。
