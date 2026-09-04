# Database schema

数据库结构由 Flyway 管理。应用启动时会自动执行 `src/main/resources/db/migration/core` 中尚未应用的迁移；不要再手工执行建表 SQL。
