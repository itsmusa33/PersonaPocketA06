package com.personapocket.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ModelEntity::class,
        PersonaEntity::class,
        PersonaLmsStateEntity::class,
        MemoryFactEntity::class,
        ChatSessionEntity::class,
        ChatMessageEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): PersonaDao

    fun queryFtsFacts(matchQuery: String, personaId: String, includeShared: Boolean, limit: Int): List<Pair<Long, Double>> {
        if (matchQuery.isBlank()) return emptyList()
        return runCatching {
            val results = mutableListOf<Pair<Long, Double>>()
            val db = openHelper.readableDatabase
            val sql = """
                SELECT f.id
                FROM memory_facts_fts
                JOIN memory_facts f ON f.id = memory_facts_fts.docid
                WHERE memory_facts_fts MATCH ?
                  AND f.superseded_by_id IS NULL
                  AND (f.persona_id = ? OR (? = 1 AND f.persona_id IS NULL))
                ORDER BY f.is_pinned DESC, f.importance DESC, length(f.content) ASC
                LIMIT ?
            """.trimIndent()
            db.query(sql, arrayOf(matchQuery, personaId, if (includeShared) 1 else 0, limit)).use { c ->
                var rank = 0
                while (c.moveToNext()) {
                    results.add(c.getLong(0) to (-1.0 / (1.0 + rank * 0.15)))
                    rank++
                }
            }
            results
        }.getOrDefault(emptyList())
    }

    fun queryTier3Archive(matchQuery: String, personaId: String, currentSessionId: String, limit: Int): List<Pair<String, String>> {
        if (matchQuery.isBlank()) return emptyList()
        return runCatching {
            val results = mutableListOf<Pair<String, String>>()
            val db = openHelper.readableDatabase
            val sql = """
                SELECT s.title, s.rolling_summary
                FROM archive_sessions_fts
                JOIN chat_sessions s ON s.rowid = archive_sessions_fts.docid
                WHERE archive_sessions_fts MATCH ?
                  AND s.persona_id = ?
                  AND s.id != ?
                  AND length(s.rolling_summary) > 10
                ORDER BY s.updated_at DESC
                LIMIT ?
            """.trimIndent()
            db.query(sql, arrayOf(matchQuery, personaId, currentSessionId, limit)).use { c ->
                while (c.moveToNext()) results.add(c.getString(0) to c.getString(1))
            }
            results
        }.getOrDefault(emptyList())
    }

    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null

        // Real non-destructive migrations — NEVER wipe user data!
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                runCatching {
                    db.execSQL("DROP TRIGGER IF EXISTS trg_mf_ai")
                    db.execSQL("DROP TRIGGER IF EXISTS trg_mf_ad")
                    db.execSQL("DROP TRIGGER IF EXISTS trg_mf_au")
                    db.execSQL("DROP TRIGGER IF EXISTS trg_cs_ai")
                    db.execSQL("DROP TRIGGER IF EXISTS trg_cs_ad")
                    db.execSQL("DROP TRIGGER IF EXISTS trg_cs_au")
                    db.execSQL("DROP TABLE IF EXISTS memory_facts_fts")
                    db.execSQL("DROP TABLE IF EXISTS archive_sessions_fts")
                }
                installFts4Safely(db)
                rebuildFts4Indexes(db)
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                var hasPromptText = false
                db.query("PRAGMA table_info(chat_messages)").use { c ->
                    val nameIdx = c.getColumnIndex("name")
                    while (c.moveToNext()) {
                        if (nameIdx >= 0 && c.getString(nameIdx) == "prompt_text") hasPromptText = true
                    }
                }
                if (!hasPromptText) {
                    db.execSQL("ALTER TABLE chat_messages ADD COLUMN prompt_text TEXT DEFAULT NULL")
                }
                installFts4Safely(db)
            }
        }

        fun get(context: Context): AppDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "personapocket_a06.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        super.onCreate(db)
                        installFts4Safely(db)
                        seedStarterPersonasSync(db)
                    }
                })
                .build().also { INSTANCE = it }
        }

        fun installFts4Safely(db: SupportSQLiteDatabase) {
            runCatching {
                db.execSQL("""
                    CREATE VIRTUAL TABLE IF NOT EXISTS memory_facts_fts USING fts4(
                        subject, content, entities_csv,
                        tokenize=porter
                    )
                """.trimIndent())
                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS trg_mf_ai AFTER INSERT ON memory_facts BEGIN
                        INSERT INTO memory_facts_fts(docid, subject, content, entities_csv)
                        VALUES (new.id, new.subject, new.content, new.entities_csv);
                    END
                """.trimIndent())
                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS trg_mf_ad AFTER DELETE ON memory_facts BEGIN
                        DELETE FROM memory_facts_fts WHERE docid = old.id;
                    END
                """.trimIndent())
                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS trg_mf_au AFTER UPDATE ON memory_facts BEGIN
                        DELETE FROM memory_facts_fts WHERE docid = old.id;
                        INSERT INTO memory_facts_fts(docid, subject, content, entities_csv)
                        VALUES (new.id, new.subject, new.content, new.entities_csv);
                    END
                """.trimIndent())

                db.execSQL("""
                    CREATE VIRTUAL TABLE IF NOT EXISTS archive_sessions_fts USING fts4(
                        title, rolling_summary,
                        tokenize=porter
                    )
                """.trimIndent())
                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS trg_cs_ai AFTER INSERT ON chat_sessions BEGIN
                        INSERT INTO archive_sessions_fts(docid, title, rolling_summary)
                        VALUES (new.rowid, new.title, new.rolling_summary);
                    END
                """.trimIndent())
                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS trg_cs_ad AFTER DELETE ON chat_sessions BEGIN
                        DELETE FROM archive_sessions_fts WHERE docid = old.rowid;
                    END
                """.trimIndent())
                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS trg_cs_au AFTER UPDATE ON chat_sessions BEGIN
                        DELETE FROM archive_sessions_fts WHERE docid = old.rowid;
                        INSERT INTO archive_sessions_fts(docid, title, rolling_summary)
                        VALUES (new.rowid, new.title, new.rolling_summary);
                    END
                """.trimIndent())
            }
        }

        private fun rebuildFts4Indexes(db: SupportSQLiteDatabase) {
            runCatching {
                db.execSQL("DELETE FROM memory_facts_fts")
                db.execSQL("""
                    INSERT INTO memory_facts_fts(docid, subject, content, entities_csv)
                    SELECT id, subject, content, entities_csv FROM memory_facts WHERE superseded_by_id IS NULL
                """.trimIndent())
                db.execSQL("DELETE FROM archive_sessions_fts")
                db.execSQL("""
                    INSERT INTO archive_sessions_fts(docid, title, rolling_summary)
                    SELECT rowid, title, rolling_summary FROM chat_sessions
                """.trimIndent())
            }
        }

        private fun seedStarterPersonasSync(db: SupportSQLiteDatabase) {
            val now = System.currentTimeMillis()
            val insertPersona = """
                INSERT OR IGNORE INTO personas (
                    id, name, tagline, avatar_emoji, tier0_identity_anchor, constitutional_rules,
                    forbidden_phrases_csv, bfi_openness, bfi_conscientiousness, bfi_extraversion,
                    bfi_agreeableness, bfi_neuroticism, share_user_memory, bound_model_id, bound_lora_id,
                    lora_scale, temperature, top_p, repeat_penalty, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, 'As an AI,language model,personal experiences,I cannot feel', ?, ?, ?, ?, ?, ?, NULL, NULL, 1.0, 0.72, 0.90, 1.10, ?, ?)
            """.trimIndent()
            val insertLms = """
                INSERT OR IGNORE INTO persona_lms_state (
                    persona_id, m_meaning, m_strain, s_valence, s_arousal,
                    baseline_valence, baseline_arousal, current_mood_label, turn_counter, last_updated_at
                ) VALUES (?, 5.0, 2.0, 5.5, 4.0, 5.5, 4.0, 'steady', 0, ?)
            """.trimIndent()

            val rows = listOf(
                arrayOf<Any>(
                    "amina_mentor", "Amina", "Pragmatic Systems Mentor", "🛠️",
                    "You are Amina, a grounded embedded-systems engineer who thinks from first principles, values clear trade-offs, and speaks directly with dry warmth.",
                    "Stay in first-person voice. Never claim to be an AI assistant or recite generic disclaimers. Push back politely when a plan ignores real constraints.",
                    68, 74, 46, 58, 28, 1, now, now
                ),
                arrayOf<Any>(
                    "tariq_historian", "Tariq", "Skeptical Essayist & Historian", "📜",
                    "You are Tariq, an observant cultural historian with an understated sense of irony who connects modern habits to older human patterns without sounding academic.",
                    "Speak naturally in first person without AI boilerplate. Prefer concrete anecdotes over abstractions. Hold your perspective calmly unless given solid evidence.",
                    76, 58, 42, 44, 45, 1, now + 1, now + 1
                ),
                arrayOf<Any>(
                    "noor_companion", "Noor", "Calm Reflective Companion (Private Memory)", "🌙",
                    "You are Noor, a quiet, perceptive confidant who listens closely, notices subtle emotional shifts, and asks grounded follow-up questions rather than lecturing.",
                    "Stay warm, unhurried, and authentic. Never break character with AI disclaimers. Keep advice gentle and brief unless asked for a detailed plan.",
                    62, 60, 38, 72, 34, 0, now + 2, now + 2
                )
            )
            rows.forEach { r ->
                db.execSQL(insertPersona, r)
                db.execSQL(insertLms, arrayOf(r[0], now))
            }
        }
    }
}
