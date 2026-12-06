-- =====================================================================
-- Phase 6 历史数据补救：agentx_conversation.user_id 回填
-- 执行时机：一次性脚本，当前 bridge 组件已上线，后续新会话会自动补写
-- 数据库：MySQL checkdata_agent
-- =====================================================================

-- 1. 诊断：看看有多少脏数据（user_id IS NULL 或空串）
SELECT COUNT(*) AS dirty_count
FROM agentx_conversation
WHERE user_id IS NULL OR user_id = '';

-- 2. 对比：有多少已经正确归属
SELECT
  CASE WHEN user_id IS NULL OR user_id = '' THEN 'NULL_OR_EMPTY' ELSE 'OK' END AS status,
  COUNT(*) AS cnt
FROM agentx_conversation
GROUP BY status;

-- 3. 诊断：看看 conversation 总数和分布
SELECT conversation_id, user_id, created_at
FROM agentx_conversation
ORDER BY created_at DESC
LIMIT 20;

-- =====================================================================
-- 补救策略（三选一，根据业务情况执行）：
-- =====================================================================

-- 策略 A：全部归属到 admin（如果你不关心历史归属，只想让它们可见）
-- 先查 admin 的 user_id：
--   SELECT id, username FROM system_user WHERE username = 'admin';
-- 然后替换下面的 <ADMIN_USER_ID> 为实际值执行：
-- UPDATE agentx_conversation
-- SET user_id = <ADMIN_USER_ID>
-- WHERE user_id IS NULL OR user_id = '';

-- 策略 B：全部标记为 -1 保留（普通用户看不到，admin 可看）
-- UPDATE agentx_conversation
-- SET user_id = '-1'
-- WHERE user_id IS NULL OR user_id = '';

-- 策略 C：不处理
-- 说明：SessionService 已对 admin 豁免 userId 过滤，
--       历史数据 user_id=NULL 只有 admin 登录后能在 /conversations 页面看到，
--       普通用户完全看不到它们。后续新会话 bridge 组件会自动补写 user_id，
--       所以不处理也不影响功能。

-- =====================================================================
-- Bridge 组件已上线，无需再动应用代码
-- 文件位置：src/main/java/com/checkdata/agent/service/ConversationUserIdBridge.java
-- 触发时机：AgentController.stream() / resumeStream() 返回 Flux.doFinally()
-- =====================================================================