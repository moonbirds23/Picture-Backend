# Moonbird23 Picture-Backend（核心资产与高并发图库服务）

基于 **Java 21 + Spring Boot 3.5 + PostgreSQL 16 + Redis 7 + RabbitMQ 3.13 + Caffeine** 构建的云图库核心资产服务，与 `ai-agent` 共同构成 Moonbird23 多模态云图库与 AI 协作平台。负责用户与安全认证、私人/团队空间配额治理、图片全生命周期与审核发布、腾讯云 COS 对象存储、Transactional Outbox 跨服务事件投递与公共图库多级缓存。

---

## 核心工程特性

- **统一认证与即时撤销**：基于 Sa-Token 1.46 + Redis DB 1 无状态共享登录态；配合数据库 `auth_version` 递增与安全审计表（`core.user_security_audit`），禁用账号/角色变更后经 Redis Pub/Sub 秒级淘汰本地缓存并强制踢下线。
- **空间配额高并发防超额 & 短事务瘦身**：
  - 彻底将腾讯云 COS 上传/下载与 TMS/IMS 审核等慢网络 I/O 移出数据库事务与锁作用域。
  - 提供可插拔 `SpaceQuotaGuard` 双策略：`db-cas`（默认：锁外预检 + 短事务 `version`/数量/体积原子 CAS + 失败自动补偿清理）与 `redis-lua`（Redis DB 0 Lua 原子预占，100% 提前拦截超量 COS 上传，异常自动降级 DB CAS）。
  - PostgreSQL `V10__space_quota_constraints.sql` 施加 `CHECK` 硬约束兜底，删除采用 `GREATEST(0, ...)` 防负扣减，清理失败经 `REQUIRES_NEW` 持久化入队 `core.object_cleanup_task`。
- **Transactional Outbox + RabbitMQ 异步解耦**：
  - `upload` / `edit` / `publish` / `review` / `delete` 在同一本地事务内落盘 `core.outbox_event`（V11），载荷严格脱敏（不存用户 Bearer Token / Base64 / Prompt）。
  - `OutboxRelayJob` 基于 `SELECT ... FOR UPDATE SKIP LOCKED` + Publisher Confirm + Mandatory Return 可靠投递至 `picture.events.exchange`（Topic），路由至 `ai.picture.index.queue`、`ai.picture.metadata.queue` 与 `core.cos.cleanup.queue`，支持 `5s → 30s → DLQ` 重试及 `/api/v1/admin/outbox/{id}/replay` 管理员人工重放。
  - 提供无用户 Token 依赖的系统内部通道 `/internal/v1/system/pictures/{id}/{metadata|content|profile-status}`（`X-Internal-Token` + `X-System-Principal` + `moderation_state='PASS'` 门禁），供异步消费端安全回调。
- **20 万级数据 SQL 调优 & 多级缓存一致性**：
  - `V12__picture_query_indexes.sql` 构建覆盖局部联合索引（`idx_picture_public_policy_feed` / `idx_picture_public_category_feed`）、`tags` `jsonb_path_ops` GIN、`name` `pg_trgm` GIN 以及多列扩展统计信息 `core.st_picture_public_corr`（根治 450x 基数误估）。
  - 支持 Keyset 游标分页与深页码自动 Deferred Join（延迟关联）；消除列表与内部目录接口 N+1 / 3N+1 查询。
  - 封装 **L1 Caffeine + L2 Redis (DB 0)** 多级缓存（30s 空值防穿透、JVM Singleflight + Redis NX 锁防击穿、300s + 0~60s 随机 TTL 防雪崩、逻辑版本号 `INCR` + Redis Pub/Sub O(1) 全局广播失效，暴露 Micrometer Prometheus 命中率指标）。

---

## 压测实测数据摘要

完整压测报告、原始 `EXPLAIN (ANALYZE, BUFFERS)` 计划与 k6 脚本位于 [`picture-ai-platform/benchmarks/BENCHMARK_REPORT.md`](https://github.com/moonbirds23/picture-ai-platform/blob/feat/backend-upgrade/benchmarks/BENCHMARK_REPORT.md)：

| 场景 | 优化前基线 | 优化后实测 | 提升效果 |
| :--- | :--- | :--- | :--- |
| 20 万表分类 Feed (`category='风景' LIMIT 20`) | `45.526 ms` (9,339 Buffers) | **`0.255 ms`** (23 Buffers) | **178.5x** |
| 20 万表第 5000 页深分页 (`OFFSET 100000`) | `168.376 ms` (15.5MB 磁盘排序) | Deferred Join **`15.754 ms`** / Keyset **`0.082 ms`** | **10.7x / 2,053x** |
| 20 万表模糊检索 (`ILIKE '%赛博夜景-1999%'`) | `75.748 ms` (Parallel Seq Scan) | **`1.323 ms`** (`pg_trgm` GIN) | **57.3x** |
| 100 VU × 30s 公共图库读（含 5% 穿透探针） | 直连 PG：`610.5 QPS` / `P95 364.4 ms` | Caffeine+Redis：**`2,524.2 QPS`** / **`P95 43.9 ms`** | **4.13x QPS，P95 降 88%** |
| 50 并发抢 5 额度 × 10 轮 + 20 并发删图 | TOCTOU 超写 / 锁内 COS I/O | **0 超额 / 0 负扣减 / 账实 100% 一致** | `redis-lua` 100% 提前拦截 COS |
| 50 并发突发上传（模拟 2,000ms 视觉分析） | 同步：`P50 14.3s` / `P95 24.3s` | Outbox+MQ：**`P50 119ms`** / **`P95 157ms`** | **P95 降低 155x，0 丢消息** |

---

## 本地构建与测试

```bash
# 运行默认单元测试（113 项，无需外部依赖）
JAVA_HOME=/path/to/jdk-21 mvn test

# 运行高并发空间配额集成测试（真实 PostgreSQL 16 + Redis 7）
RUN_EXTERNAL_INTEGRATION_TESTS=true \
DB_URL="jdbc:postgresql://127.0.0.1:5432/picture_ai?currentSchema=core,public" \
DB_USERNAME=postgres DB_PASSWORD=<pass> \
REDIS_HOST=127.0.0.1 REDIS_PORT=6379 \
mvn -Dtest=SpaceQuotaConcurrencyIT test

# 运行 Outbox + RabbitMQ 可靠性集成测试
RUN_MQ_INTEGRATION_TESTS=true \
RABBITMQ_HOST=127.0.0.1 RABBITMQ_PORT=5672 \
mvn -Dtest=OutboxRabbitMqReliabilityIT test
```

> **安全提示**：本地开发配置 `src/main/resources/application-local.yml` 已加入 `.gitignore`，严禁将任何真实云厂商密钥或数据库密码提交至 Git。
