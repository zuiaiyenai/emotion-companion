# PostgreSQL 数据模型

[Flyway V1–V6](../../backend/src/main/resources/db/migration/) 是结构依据。业务 ID 主要是 varchar(36)，时间使用带时区时间戳。以下箭头从父记录指向子记录。

| 迁移 | 表、关系与关键约束 |
|---|---|
| V1 | app_user.username 唯一，只存 password_hash。app_user → conversation → chat_turn → chat_message。conversation_owner_idx 服务按用户和更新时间列表。回合唯一键为 conversation_id、client_message_id，one_generating_turn 是仅覆盖 generating 的唯一索引。每回合每角色一条消息。 |
| V1 | user_memory 属于用户，来源消息可空，来源删除可级联。memory_owner_idx 按用户与更新时间查询。knowledge.card 单独存公开资料、来源、许可和 vector(512)，不存用户记忆。 |
| V2 | companion_profile 以 user_id 作主外键，保存 name、tone 和 support。 |
| V3 | followup_settings 保存启用、时区、静默时段及每日上限。companion_agreement 通过 conversation_id、user_id 复合外键限定归属。source_message_id 唯一且级联删除，context_message_id 在来源移除时置空。agreement_due_idx 仅扫描 pending。 |
| V3 | followup_execution 的 agreement_id、message_id 分别唯一，关联行移除时可置空，按用户级联。daily 与 unread 索引分别服务当日次数和未读通知。lease_token、lease_until 成对出现，避免旧实例迟到写入。 |
| V4 | memory_settings 保存总开关和暂停类别。user_memory 增加类别与约定的同用户复合外键。chat_turn 增加来源隐藏、回复隐藏与 used_memory_id，引用删除置空。隐藏上下文不等同于抹除聊天历史。 |
| V5 | communication_style 以 JSONB 存结构化特征，style_owner_updated_idx 服务列表。companion_style_selection 每账号一条选择，以 user_id、style_id 复合外键阻止跨账号绑定。 |
| V6 | conversation 和 user_memory 对 app_user 外键改为删除级联，配合其他表用户外键和 Java 注销流程。 |

## 验证

在专用数据库查询 `SELECT version, success FROM flyway_schema_history ORDER BY installed_rank`。本轮新实例成功应用六次迁移。多实例验证按同一 agreement_id 关联 followup_execution.message_id 和 chat_message.id，并独立按 turn_id 计数，避免只查状态漏掉重复消息。

Redis 负责 Session、验证码、频控和临时导入材料。重建空 Redis 会丢失这些临时状态，需要重新登录。PostgreSQL 和 Redis 之间没有分布式提交，不能据此宣称历史备份或外部副本已擦除。
