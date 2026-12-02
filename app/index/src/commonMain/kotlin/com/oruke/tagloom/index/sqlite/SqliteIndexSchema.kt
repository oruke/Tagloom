package com.oruke.tagloom.index.sqlite


/** 管理可重建搜索索引的固定 SQLite schema。 */
internal object SqliteIndexSchema {
    /**
     * 配置数据库耐久性与安全选项，并以幂等方式初始化当前 schema。
     *
     * 索引可重建，因此首版不做原地迁移；若库中已有业务表且 schema 版本不一致，必须在执行任何
     * 新版本建表或建索引 DDL 前抛出 [SqliteIndexSchemaMismatchException]，避免旧表缺少新增列时
     * 先触发普通 SQL 缺列错误而绕过上层的自动删库重建流程。
     *
     * @param connection 已通过密钥验证的加密连接。
     */
    fun initialize(connection: SqliteDriver) {
        // 步骤 1：恢复每次打开连接必须生效的耐久性与安全设置。
        CONFIGURATION_STATEMENTS.forEach { connection.execute(it) }
        // 步骤 2：对已有业务表的旧索引先检查协议版本，避免新版本建索引 DDL 在旧表结构上直接报缺列异常。
        verifyExistingSchemaCompatibility(connection)
        // 步骤 3：空白库或同版本库执行幂等 DDL，并写入/复核当前 schema 版本。
        SCHEMA_STATEMENTS.forEach { connection.execute(it) }
        connection.execute(
            "INSERT OR IGNORE INTO index_meta(meta_key, meta_value) VALUES(?, ?)",
            listOf(SCHEMA_VERSION_KEY, SCHEMA_VERSION),
        )
        val actualVersion = readSchemaVersion(connection)
        if (actualVersion != SCHEMA_VERSION) {
            throw SqliteIndexSchemaMismatchException(
                "SQLite 索引 schema 不兼容，需要删除派生索引并重建",
            )
        }
    }

    /**
     * 在执行当前版本 DDL 前核对已有数据库的 schema 版本兼容性。
     *
     * 空白库直接放行初始化；已包含业务表但缺少 `index_meta` 表、缺少版本号或版本号不是当前版本时，
     * 立即抛出 [SqliteIndexSchemaMismatchException]，交由上层删除派生索引并从权威快照重建。
     *
     * @param connection 已通过页认证的加密连接。
     */
    private fun verifyExistingSchemaCompatibility(connection: SqliteDriver) {
        val existingTables = connection.query(
            "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'",
        ) { rows ->
            buildSet {
                while (rows.next()) {
                    rows.text("name")?.let(::add)
                }
            }
        }
        if (existingTables.isEmpty()) {
            return
        }
        if (INDEX_META_TABLE !in existingTables) {
            throw SqliteIndexSchemaMismatchException(
                "SQLite 索引缺少版本元数据表，需要删除派生索引并重建",
            )
        }
        val existingVersion = readSchemaVersion(connection)
        if (existingVersion != SCHEMA_VERSION) {
            throw SqliteIndexSchemaMismatchException(
                "SQLite 索引 schema 不兼容，需要删除派生索引并重建",
            )
        }
    }

    /**
     * 读取 `index_meta` 中记录的索引协议版本。
     *
     * @param connection 已包含 `index_meta` 表的加密连接。
     * @return 已持久化的版本号文本；未找到版本行时为空。
     */
    private fun readSchemaVersion(connection: SqliteDriver): String? = connection.query(
        "SELECT meta_value FROM index_meta WHERE meta_key = ?",
        listOf(SCHEMA_VERSION_KEY),
    ) { rows ->
        if (rows.next()) rows.text("meta_value") else null
    }

    /** 记录索引协议版本与 checkpoint 的元数据表名。 */
    private const val INDEX_META_TABLE: String = "index_meta"

    /** SQLite 索引协议版本在元数据表中的键。 */
    private const val SCHEMA_VERSION_KEY: String = "schema_version"

    /** 当前 SQLite 索引协议版本。 */
    private const val SCHEMA_VERSION: String = "4"

    /** 每次打开连接必须恢复的数据库级设置。 */
    private val CONFIGURATION_STATEMENTS: List<String> = listOf(
        "PRAGMA foreign_keys = ON",
        "PRAGMA journal_mode = DELETE",
        "PRAGMA synchronous = FULL",
        "PRAGMA busy_timeout = 5000",
        "PRAGMA temp_store = MEMORY",
        "PRAGMA secure_delete = ON",
        "PRAGMA trusted_schema = OFF",
    )

    /** 当前版本完整且可从零创建的索引 schema。 */
    private val SCHEMA_STATEMENTS: List<String> = listOf(
        """
        CREATE TABLE IF NOT EXISTS index_meta(
            meta_key TEXT PRIMARY KEY NOT NULL,
            meta_value TEXT NOT NULL
        )
        """.trimIndent(),
        """
        CREATE TABLE IF NOT EXISTS note_documents(
            note_id TEXT PRIMARY KEY NOT NULL,
            revision TEXT NOT NULL,
            title TEXT NOT NULL,
            body_text TEXT NOT NULL,
            updated_at TEXT NOT NULL,
            ai_access_policy TEXT NOT NULL DEFAULT 'ALLOW'
        )
        """.trimIndent(),
        """
        CREATE INDEX IF NOT EXISTS note_documents_by_ai_policy
        ON note_documents(ai_access_policy, updated_at DESC, note_id ASC)
        """.trimIndent(),
        """
        CREATE VIRTUAL TABLE IF NOT EXISTS note_fts USING fts5(
            note_id UNINDEXED,
            title,
            body_text,
            tokenize = 'trigram'
        )
        """.trimIndent(),
        """
        CREATE TABLE IF NOT EXISTS note_tags(
            note_id TEXT NOT NULL REFERENCES note_documents(note_id) ON DELETE CASCADE,
            tag_id TEXT NOT NULL,
            PRIMARY KEY(note_id, tag_id)
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS note_tags_by_tag ON note_tags(tag_id, note_id)",
        """
        CREATE TABLE IF NOT EXISTS note_properties(
            note_id TEXT NOT NULL REFERENCES note_documents(note_id) ON DELETE CASCADE,
            property_id TEXT NOT NULL,
            canonical_value TEXT NOT NULL,
            PRIMARY KEY(note_id, property_id)
        )
        """.trimIndent(),
        """
        CREATE INDEX IF NOT EXISTS note_properties_by_value
        ON note_properties(property_id, canonical_value, note_id)
        """.trimIndent(),
        """
        CREATE TABLE IF NOT EXISTS note_links(
            source_note_id TEXT NOT NULL REFERENCES note_documents(note_id) ON DELETE CASCADE,
            source_block_id TEXT,
            target_note_id TEXT NOT NULL,
            target_block_id TEXT,
            link_type TEXT NOT NULL
        )
        """.trimIndent(),
        """
        CREATE INDEX IF NOT EXISTS note_links_by_target
        ON note_links(target_note_id, target_block_id, source_note_id)
        """.trimIndent(),
        """
        CREATE TABLE IF NOT EXISTS note_vectors(
            note_id TEXT NOT NULL REFERENCES note_documents(note_id) ON DELETE CASCADE,
            block_id TEXT NOT NULL,
            model_fingerprint TEXT NOT NULL,
            content_hash TEXT NOT NULL,
            dimensions INTEGER NOT NULL,
            vector_data TEXT NOT NULL,
            updated_at TEXT NOT NULL,
            PRIMARY KEY(note_id, block_id, model_fingerprint)
        )
        """.trimIndent(),
        """
        CREATE INDEX IF NOT EXISTS note_vectors_by_model
        ON note_vectors(model_fingerprint, note_id)
        """.trimIndent(),
        """
        CREATE TABLE IF NOT EXISTS memory_access_stats(
            note_id TEXT PRIMARY KEY NOT NULL REFERENCES note_documents(note_id) ON DELETE CASCADE,
            access_count INTEGER NOT NULL DEFAULT 0,
            last_accessed_at TEXT NOT NULL
        )
        """.trimIndent(),
    )
}
