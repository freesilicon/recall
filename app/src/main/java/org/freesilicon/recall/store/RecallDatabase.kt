package org.freesilicon.recall.store

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.system.Os
import org.freesilicon.recall.engine.QuantizedVector
import org.freesilicon.recall.engine.VectorMath
import org.freesilicon.recall.model.OcrBox
import org.freesilicon.recall.model.ScreenshotRecord
import org.freesilicon.recall.model.ScreenshotStatus
import org.freesilicon.recall.model.SearchResult
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.abs

sealed interface BeginImportResult {
    data class Reserved(val id: Long, val generation: Long) : BeginImportResult
    data class Duplicate(val existingId: Long) : BeginImportResult
}

data class DeletedPaths(
    val localImagePath: String,
    val thumbnailPath: String,
)

class RecallDatabase(
    context: Context,
    dbName: String = DEFAULT_DB_NAME,
    private val preferFts5: Boolean = true,
) : SQLiteOpenHelper(context.applicationContext, dbName, null, DB_VERSION) {

    private val dbFile: File? = if (dbName == ":memory:") null else context.applicationContext.getDatabasePath(dbName)
    @Volatile
    private var fts5Active: Boolean? = null

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE screenshots (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                content_sha256 TEXT NOT NULL UNIQUE,
                source_uri TEXT NOT NULL,
                local_image_path TEXT NOT NULL,
                thumbnail_path TEXT NOT NULL,
                display_name TEXT NOT NULL,
                width INTEGER NOT NULL,
                height INTEGER NOT NULL,
                imported_at_ms INTEGER NOT NULL,
                import_generation INTEGER NOT NULL,
                status TEXT NOT NULL,
                ocr_text TEXT NOT NULL DEFAULT '',
                ocr_boxes_json TEXT NOT NULL DEFAULT '[]'
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_screenshots_imported_at ON screenshots(imported_at_ms DESC)")

        db.execSQL(
            """
            CREATE TABLE generation_fence (
                id INTEGER PRIMARY KEY CHECK (id = 1),
                next_generation INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("INSERT INTO generation_fence(id, next_generation) VALUES(1, 1)")

        if (preferFts5 && supportsFts5(db)) {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE ocr_fts USING fts5(
                    screenshot_id UNINDEXED,
                    display_name,
                    ocr_text,
                    tokenize = 'unicode61'
                )
                """.trimIndent(),
            )
            fts5Active = true
        } else {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE ocr_fts USING fts4(
                    screenshot_id,
                    display_name,
                    ocr_text,
                    tokenize=unicode61,
                    notindexed=screenshot_id
                )
                """.trimIndent(),
            )
            fts5Active = false
        }

        db.execSQL(
            """
            CREATE TABLE embeddings (
                screenshot_id INTEGER PRIMARY KEY,
                dim INTEGER NOT NULL,
                scale REAL NOT NULL,
                norm REAL NOT NULL,
                vector_int8 BLOB NOT NULL,
                FOREIGN KEY(screenshot_id) REFERENCES screenshots(id) ON DELETE CASCADE
            )
            """.trimIndent(),
        )
    }

    private fun supportsFts5(db: SQLiteDatabase): Boolean {
        return try {
            db.rawQuery("PRAGMA compile_options", null).use { c ->
                while (c.moveToNext()) {
                    if (c.getString(0).equals("ENABLE_FTS5", ignoreCase = true)) {
                        return true
                    }
                }
            }
            false
        } catch (_: Throwable) {
            false
        }
    }

    private fun isFts5(db: SQLiteDatabase): Boolean {
        fts5Active?.let { return it }
        val detected = try {
            db.rawQuery("SELECT sql FROM sqlite_master WHERE name = 'ocr_fts' LIMIT 1", null).use { c ->
                c.moveToFirst() && c.getString(0).contains("fts5", ignoreCase = true)
            }
        } catch (_: Throwable) {
            false
        }
        fts5Active = detected
        return detected
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 7) {
            // Upgraded to FP16 MobileCLIP-S0 vision embeddings + EXIF-upright camera orientation;
            // drop old embeddings and mark existing indexed rows INDEXING to re-index cleanly.
            db.execSQL("DELETE FROM embeddings")
            db.execSQL("UPDATE screenshots SET status = '${ScreenshotStatus.INDEXING.name}' WHERE status = '${ScreenshotStatus.INDEXED.name}'")
        }
    }

    fun getPendingScreenshots(): List<ScreenshotRecord> =
        getAllScreenshots().filter { it.status == ScreenshotStatus.INDEXING }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        enforceOwnerOnlyPermissions()
    }

    fun enforceOwnerOnlyPermissions() {
        val f = dbFile ?: return
        listOf(f, File("${f.absolutePath}-wal"), File("${f.absolutePath}-shm"), File("${f.absolutePath}-journal"))
            .filter { it.exists() }
            .forEach { target ->
                try {
                    Os.chmod(target.absolutePath, MODE_0600)
                } catch (_: Throwable) {
                    target.setReadable(true, true)
                    target.setWritable(true, true)
                }
            }
    }

    fun beginImport(
        contentSha256: String,
        sourceUri: String,
        localImagePath: String,
        thumbnailPath: String,
        displayName: String,
        width: Int,
        height: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): BeginImportResult {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            db.rawQuery(
                "SELECT id, status FROM screenshots WHERE content_sha256 = ? LIMIT 1",
                arrayOf(contentSha256),
            ).use { c ->
                if (c.moveToFirst()) {
                    val existingId = c.getLong(0)
                    val status = c.getString(1)
                    if (status != ScreenshotStatus.FAILED.name) {
                        db.setTransactionSuccessful()
                        return BeginImportResult.Duplicate(existingId)
                    }
                    // Allow retrying a previously FAILED import with a fresh monotonic generation.
                    deleteFtsById(db, existingId)
                    db.delete("embeddings", "screenshot_id = ?", arrayOf(existingId.toString()))
                    db.delete("screenshots", "id = ?", arrayOf(existingId.toString()))
                }
            }

            val gen: Long = db.rawQuery(
                "SELECT next_generation FROM generation_fence WHERE id = 1",
                null,
            ).use { c ->
                if (c.moveToFirst()) c.getLong(0) else 1L
            }
            db.execSQL("UPDATE generation_fence SET next_generation = ?", arrayOf(gen + 1L))

            val values = ContentValues().apply {
                put("content_sha256", contentSha256)
                put("source_uri", sourceUri)
                put("local_image_path", localImagePath)
                put("thumbnail_path", thumbnailPath)
                put("display_name", displayName)
                put("width", width)
                put("height", height)
                put("imported_at_ms", nowMs)
                put("import_generation", gen)
                put("status", ScreenshotStatus.INDEXING.name)
                put("ocr_text", "")
                put("ocr_boxes_json", "[]")
            }
            val rowId = db.insertOrThrow("screenshots", null, values)
            db.setTransactionSuccessful()
            return BeginImportResult.Reserved(rowId, gen)
        } finally {
            db.endTransaction()
            enforceOwnerOnlyPermissions()
        }
    }

    /**
     * Generation-guarded commit: fails closed if the row was deleted or replaced
     * while indexing was in flight, preventing resurrection in screenshots/FTS5/embeddings.
     */
    fun commitIndexResult(
        screenshotId: Long,
        expectedGeneration: Long,
        ocrText: String,
        ocrBoxes: List<OcrBox>,
        quantizedVector: QuantizedVector,
    ): Boolean {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            var activeGeneration: Long? = null
            var displayName = ""
            db.rawQuery(
                "SELECT import_generation, display_name FROM screenshots WHERE id = ? LIMIT 1",
                arrayOf(screenshotId.toString()),
            ).use { c ->
                if (c.moveToFirst()) {
                    activeGeneration = c.getLong(0)
                    displayName = c.getString(1)
                }
            }

            if (activeGeneration == null || activeGeneration != expectedGeneration) {
                return false
            }

            val values = ContentValues().apply {
                put("status", ScreenshotStatus.INDEXED.name)
                put("ocr_text", ocrText)
                put("ocr_boxes_json", encodeBoxesJson(ocrBoxes))
            }
            val updated = db.update(
                "screenshots",
                values,
                "id = ? AND import_generation = ?",
                arrayOf(screenshotId.toString(), expectedGeneration.toString()),
            )
            if (updated != 1) {
                return false
            }

            deleteFtsById(db, screenshotId)
            val ftsValues = ContentValues().apply {
                put("screenshot_id", screenshotId)
                put("display_name", displayName)
                put("ocr_text", ocrText)
            }
            db.insertOrThrow("ocr_fts", null, ftsValues)

            val embValues = ContentValues().apply {
                put("screenshot_id", screenshotId)
                put("dim", quantizedVector.values.size)
                put("scale", quantizedVector.scale)
                put("norm", quantizedVector.norm)
                put("vector_int8", quantizedVector.values)
            }
            db.insertWithOnConflict(
                "embeddings",
                null,
                embValues,
                SQLiteDatabase.CONFLICT_REPLACE,
            )

            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
            enforceOwnerOnlyPermissions()
        }
    }

    fun markFailed(screenshotId: Long, expectedGeneration: Long): Boolean {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            val values = ContentValues().apply {
                put("status", ScreenshotStatus.FAILED.name)
            }
            val updated = db.update(
                "screenshots",
                values,
                "id = ? AND import_generation = ?",
                arrayOf(screenshotId.toString(), expectedGeneration.toString()),
            )
            if (updated == 1) {
                db.setTransactionSuccessful()
                return true
            }
            return false
        } finally {
            db.endTransaction()
        }
    }

    fun deleteScreenshot(screenshotId: Long): DeletedPaths? {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            var paths: DeletedPaths? = null
            db.rawQuery(
                "SELECT local_image_path, thumbnail_path FROM screenshots WHERE id = ? LIMIT 1",
                arrayOf(screenshotId.toString()),
            ).use { c ->
                if (c.moveToFirst()) {
                    paths = DeletedPaths(c.getString(0), c.getString(1))
                }
            }
            if (paths == null) {
                db.setTransactionSuccessful()
                return null
            }
            deleteFtsById(db, screenshotId)
            db.delete("embeddings", "screenshot_id = ?", arrayOf(screenshotId.toString()))
            db.delete("screenshots", "id = ?", arrayOf(screenshotId.toString()))
            db.setTransactionSuccessful()
            return paths
        } finally {
            db.endTransaction()
            enforceOwnerOnlyPermissions()
        }
    }

    /**
     * Updates generation-scoped private paths after atomic staging; fails closed if
     * the row was deleted or replaced while indexing was in flight.
     */
    fun updatePrivatePaths(
        screenshotId: Long,
        expectedGeneration: Long,
        localImagePath: String,
        thumbnailPath: String,
    ): Boolean {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            val values = ContentValues().apply {
                put("local_image_path", localImagePath)
                put("thumbnail_path", thumbnailPath)
            }
            val updated = db.update(
                "screenshots",
                values,
                "id = ? AND import_generation = ?",
                arrayOf(screenshotId.toString(), expectedGeneration.toString()),
            )
            if (updated == 1) {
                db.setTransactionSuccessful()
                return true
            }
            return false
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Uses `bindLong` so SQLite FTS4/FTS5 integer `screenshot_id` values match accurately
     * (string-bound `delete()` leaves integer FTS rows orphaned).
     */
    private fun deleteFtsById(db: SQLiteDatabase, screenshotId: Long) {
        db.compileStatement("DELETE FROM ocr_fts WHERE screenshot_id = ?").use { stmt ->
            stmt.bindLong(1, screenshotId)
            stmt.executeUpdateDelete()
        }
    }

    fun getAllScreenshots(): List<ScreenshotRecord> {
        val db = readableDatabase
        val list = ArrayList<ScreenshotRecord>()
        db.rawQuery(
            """
            SELECT id, content_sha256, source_uri, local_image_path, thumbnail_path,
                   display_name, width, height, imported_at_ms, import_generation,
                   status, ocr_text, ocr_boxes_json
            FROM screenshots
            ORDER BY imported_at_ms DESC, id DESC
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                list.add(readRecord(c))
            }
        }
        return list
    }

    fun getScreenshotById(id: Long): ScreenshotRecord? {
        val db = readableDatabase
        db.rawQuery(
            """
            SELECT id, content_sha256, source_uri, local_image_path, thumbnail_path,
                   display_name, width, height, imported_at_ms, import_generation,
                   status, ocr_text, ocr_boxes_json
            FROM screenshots
            WHERE id = ?
            LIMIT 1
            """.trimIndent(),
            arrayOf(id.toString()),
        ).use { c ->
            return if (c.moveToFirst()) readRecord(c) else null
        }
    }

    fun countFtsRows(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM ocr_fts", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun countEmbeddingRows(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM embeddings", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun search(
        query: String,
        queryVector: QuantizedVector,
        limit: Int = 60,
    ): List<SearchResult> {
        val all = getAllScreenshots()
        if (query.isBlank()) {
            return all.take(limit).map { rec ->
                SearchResult(
                    screenshot = rec,
                    score = 1f,
                    semanticScore = 1f,
                    lexicalScore = 0f,
                    matchedSnippet = rec.ocrBoxes.firstOrNull()?.text ?: rec.ocrText.take(64).ifBlank { null },
                    matchedBox = rec.ocrBoxes.firstOrNull(),
                )
            }
        }

        val db = readableDatabase
        val useFts5 = isFts5(db)
        val lexicalScores = HashMap<Long, Float>()
        val ftsExpr = buildSafeFtsQuery(query, useFts5)
        if (ftsExpr != null) {
            if (useFts5) {
                db.rawQuery(
                    "SELECT screenshot_id, bm25(ocr_fts) AS rank FROM ocr_fts WHERE ocr_fts MATCH ? ORDER BY rank LIMIT ?",
                    arrayOf(ftsExpr, (limit * 2).toString()),
                ).use { c ->
                    while (c.moveToNext()) {
                        val sid = c.getLong(0)
                        val bm25 = c.getDouble(1)
                        val mag = abs(bm25)
                        val norm = (mag / (1.0 + mag)).toFloat().coerceIn(0f, 1f)
                        lexicalScores[sid] = norm
                    }
                }
            } else {
                db.rawQuery(
                    "SELECT screenshot_id, matchinfo(ocr_fts, 'pcx') FROM ocr_fts WHERE ocr_fts MATCH ? LIMIT ?",
                    arrayOf(ftsExpr, (limit * 2).toString()),
                ).use { c ->
                    while (c.moveToNext()) {
                        val sid = c.getLong(0)
                        val info = c.getBlob(1)
                        lexicalScores[sid] = scoreFts4MatchInfo(info)
                    }
                }
            }
        }

        val semanticScores = HashMap<Long, Float>()
        db.rawQuery(
            "SELECT screenshot_id, scale, norm, vector_int8 FROM embeddings",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val sid = c.getLong(0)
                val scale = c.getFloat(1)
                val norm = c.getFloat(2)
                val blob = c.getBlob(3)
                val vec = QuantizedVector(blob, scale, norm)
                semanticScores[sid] = VectorMath.cosineSimilarity(queryVector, vec)
            }
        }

        val tokens = extractSearchTokens(query)
        val isCodeQuery = isCodeOrIdentifierQuery(query)
        val hasLexicalHit = lexicalScores.isNotEmpty()
        val topSem = semanticScores.values.maxOrNull() ?: 0f
        val adaptiveSemFloor = maxOf(SEMANTIC_MATCH_THRESHOLD, topSem * SEMANTIC_TOP_RATIO)

        return all.mapNotNull { rec ->
            val lex = lexicalScores[rec.id] ?: 0f
            val sem = semanticScores[rec.id] ?: 0f
            val exactBonus = if (rec.ocrText.contains(query, ignoreCase = true) ||
                rec.displayName.contains(query, ignoreCase = true)
            ) {
                0.25f
            } else {
                0f
            }
            // For digit/code/ID queries ("4829", "1Z999...", "$27.50") with lexical hits,
            // suppress unrelated visual-only noise.
            if (isCodeQuery && hasLexicalHit && lex <= 0f && exactBonus <= 0f) {
                return@mapNotNull null
            }
            if (lex <= 0f && exactBonus <= 0f && sem < adaptiveSemFloor) {
                return@mapNotNull null
            }

            // Calibrate FP16 MobileCLIP cross-modal cosine (~0.17..0.32 true matches vs ~0.06..0.14 non-matches)
            // into [0, 1] display confidence.
            val semCalibrated = ((sem - 0.12f) / 0.20f).coerceIn(0f, 1f)
            val lexWeight = if (isCodeQuery) 0.72f else 0.38f
            val semWeight = 1f - lexWeight
            val score = (lexWeight * lex + semWeight * semCalibrated + exactBonus).coerceIn(0f, 1f)

            val matchedBox = rec.ocrBoxes.firstOrNull { box ->
                val lower = box.text.lowercase(Locale.ROOT)
                tokens.any { t -> lower.contains(t) }
            } ?: rec.ocrBoxes.firstOrNull()

            val snippet = extractSnippet(rec.ocrText, tokens) ?: matchedBox?.text
            SearchResult(
                screenshot = rec,
                score = score,
                semanticScore = sem,
                lexicalScore = lex,
                matchedSnippet = snippet,
                matchedBox = matchedBox,
            )
        }.sortedByDescending { it.score }
            .take(limit)
    }

    private fun extractSnippet(ocrText: String, tokens: List<String>): String? {
        if (ocrText.isBlank()) return null
        val lower = ocrText.lowercase(Locale.ROOT)
        for (token in tokens) {
            val idx = lower.indexOf(token)
            if (idx >= 0) {
                val start = (idx - 18).coerceAtLeast(0)
                val end = (idx + token.length + 34).coerceAtMost(ocrText.length)
                val prefix = if (start > 0) "…" else ""
                val suffix = if (end < ocrText.length) "…" else ""
                return prefix + ocrText.substring(start, end).replace('\n', ' ').trim() + suffix
            }
        }
        return ocrText.lineSequence().firstOrNull { it.isNotBlank() }?.take(56)
    }

    private fun buildSafeFtsQuery(raw: String, useFts5: Boolean): String? {
        val tokens = extractSearchTokens(raw).take(8)
        if (tokens.isEmpty()) return null
        return if (useFts5) {
            tokens.joinToString(" OR ") { "\"$it\"*" }
        } else {
            tokens.joinToString(" OR ") { "$it*" }
        }
    }

    /**
     * Computes a normalized [0f, 1f] BM25-style lexical score from SQLite FTS4
     * `matchinfo(ocr_fts, 'pcx')` little-endian int32 array:
     * `[0]=phrases, [1]=cols, then 3 ints per (phrase, col): (hitsThisRow, totalHits, docsWithHit)`.
     */
    private fun scoreFts4MatchInfo(blob: ByteArray?): Float {
        if (blob == null || blob.size < 8) return 0.5f
        val ints = IntArray(blob.size / 4)
        for (i in ints.indices) {
            val base = i * 4
            ints[i] = (blob[base].toInt() and 0xFF) or
                ((blob[base + 1].toInt() and 0xFF) shl 8) or
                ((blob[base + 2].toInt() and 0xFF) shl 16) or
                ((blob[base + 3].toInt() and 0xFF) shl 24)
        }
        val phrases = ints[0].coerceAtLeast(1)
        val cols = ints[1].coerceAtLeast(1)
        var rawScore = 0.0
        for (p in 0 until phrases) {
            for (c in 0 until cols) {
                val idx = 2 + (p * cols + c) * 3
                if (idx + 2 < ints.size) {
                    val tf = ints[idx].toDouble()
                    val df = ints[idx + 2].coerceAtLeast(1).toDouble()
                    if (tf > 0.0) {
                        val colWeight = if (c == 1) 1.2 else 1.0 // slight boost for display_name/ocr_text
                        rawScore += colWeight * (tf / (tf + 1.2)) * (1.0 + kotlin.math.ln(1.0 + 10.0 / df))
                    }
                }
            }
        }
        return (rawScore / (1.0 + rawScore)).toFloat().coerceIn(0f, 1f)
    }

    private fun readRecord(c: android.database.Cursor): ScreenshotRecord {
        return ScreenshotRecord(
            id = c.getLong(0),
            contentSha256 = c.getString(1),
            sourceUri = c.getString(2),
            localImagePath = c.getString(3),
            thumbnailPath = c.getString(4),
            displayName = c.getString(5),
            width = c.getInt(6),
            height = c.getInt(7),
            importedAtMs = c.getLong(8),
            importGeneration = c.getLong(9),
            status = ScreenshotStatus.valueOf(c.getString(10)),
            ocrText = c.getString(11),
            ocrBoxes = decodeBoxesJson(c.getString(12)),
        )
    }

    private fun encodeBoxesJson(boxes: List<OcrBox>): String {
        val arr = JSONArray()
        for (b in boxes) {
            val obj = JSONObject()
            obj.put("t", b.text)
            obj.put("l", b.left.toDouble())
            obj.put("top", b.top.toDouble())
            obj.put("r", b.right.toDouble())
            obj.put("b", b.bottom.toDouble())
            arr.put(obj)
        }
        return arr.toString()
    }

    private fun decodeBoxesJson(raw: String): List<OcrBox> {
        if (raw.isBlank() || raw == "[]") return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        OcrBox(
                            text = obj.optString("t", ""),
                            left = obj.optDouble("l", 0.0).toFloat(),
                            top = obj.optDouble("top", 0.0).toFloat(),
                            right = obj.optDouble("r", 1.0).toFloat(),
                            bottom = obj.optDouble("b", 1.0).toFloat(),
                        ),
                    )
                }
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    companion object {
        private const val DEFAULT_DB_NAME = "recall.db"
        private const val DB_VERSION = 7
        private const val MODE_0600 = 384 // 0600 octal
        private const val SEMANTIC_MATCH_THRESHOLD = 0.17f
        private const val SEMANTIC_TOP_RATIO = 0.80f

        private val DOMAIN_STOPWORDS = setOf(
            "a", "an", "the", "of", "in", "on", "at", "to", "for", "with", "my", "our",
            "photo", "photos", "picture", "pictures", "image", "images",
            "screenshot", "screenshots",
        )

        /**
         * Extracts normalized search tokens while scrubbing generic domain stopwords
         * (e.g. "photo of a dog" -> ["dog"]) so lexical FTS5 matches focus on real content.
         * Falls back to unfiltered tokens if the query contains only stopwords.
         */
        internal fun extractSearchTokens(raw: String): List<String> {
            val all = raw.lowercase(Locale.ROOT)
                .split(Regex("[^a-z0-9]+"))
                .filter { it.isNotBlank() }
                .distinct()
            val filtered = all.filter { it !in DOMAIN_STOPWORDS && it.length >= 2 }
            return if (filtered.isNotEmpty()) filtered else all
        }

        /** Returns true for numeric/passcode/tracking/price queries where exact lexical recall dominates. */
        internal fun isCodeOrIdentifierQuery(query: String): Boolean {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return false
            return trimmed.any { it.isDigit() } || trimmed.startsWith("$") || trimmed.startsWith("#")
        }
    }
}
