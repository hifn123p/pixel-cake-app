package com.hifn.pixelcake.session

import com.hifn.pixelcake.core.edit.EditDocument
import com.hifn.pixelcake.core.edit.SessionJson
import com.hifn.pixelcake.core.edit.SessionRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 多项目档案的纯归并逻辑与 JSON 兼容性（JVM 单测，不依赖 Android Context）。 */
class ProjectArchiveTest {

    private fun record(uri: String, steps: Int, time: Long): SessionRecord = SessionRecord(
        srcUri = uri,
        position = 0,
        timeline = List(steps) { EditDocument() },
        updatedAtMs = time
    )

    @Test
    fun mergeUpsertsByUriOrdersByRecencyAndCaps() {
        val a = record("content://a", 1, 100L)
        val b = record("content://b", 2, 200L)
        val c = record("content://c", 3, 300L)
        val merged = ProjectArchive.merge(listOf(a, b), a.copy(updatedAtMs = 400L), 999L)
        assertEquals(listOf("content://a", "content://b"), merged.map { it.srcUri })
        assertEquals(400L, merged[0].updatedAtMs)
        // 用一条较早的快照做归并时不得把旧项目顶到最近
        val older = ProjectArchive.merge(merged, b.copy(updatedAtMs = 50L), 999L)
        assertEquals(listOf("content://a", "content://b"), older.map { it.srcUri })
        assertEquals(400L, older[0].updatedAtMs)

        val capped = ProjectArchive.merge(listOf(a, b), c, 500L, max = 2)
        assertEquals(listOf("content://c", "content://b"), capped.map { it.srcUri })
    }

    @Test
    fun mergeIgnoresBlankUriAndHonorsMonotonicTimestamp() {
        val blank = record("", 1, 999L)
        val aOld = record("content://a", 1, 100L)
        val aNew = record("content://a", 5, 200L)
        val merged = ProjectArchive.merge(listOf(aNew, aOld, blank), aOld, 1000L)
        assertEquals(1, merged.size)
        assertEquals(200L, merged[0].updatedAtMs)
        assertEquals(5, merged[0].timeline.size)
    }

    @Test
    fun legacySingleRecordDecodesWithZeroTimestamp() {
        // 旧版 session_store.xml 里的单键 JSON：没有 updatedAtMs 字段，仍可正常解码
        val legacy = """{"version":1,"srcUri":"content://legacy","position":0,"timeline":[{}]}"""
        val decoded = SessionJson.decode(legacy)
        assertTrue(decoded != null)
        assertEquals("content://legacy", decoded!!.srcUri)
        assertEquals(0L, decoded.updatedAtMs)
        assertNull(SessionJson.decode("""{"version":1,"srcUri":"","timeline":[{}]}"""))
    }

    @Test
    fun archiveFileJsonRoundTripPreservesProjectsAndOrder() {
        val file = ProjectArchive.File(
            projects = listOf(record("content://a", 1, 100L), record("content://b", 4, 200L))
        )
        val json = kotlinx.serialization.json.Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            isLenient = false
        }
        val text = json.encodeToString(ProjectArchive.File.serializer(), file)
        val decoded = json.decodeFromString(ProjectArchive.File.serializer(), text)
        assertEquals(1, decoded.version)
        assertEquals(listOf("content://a", "content://b"), decoded.projects.map { it.srcUri })
        assertEquals(4, decoded.projects[1].timeline.size)
        assertEquals(200L, decoded.projects[1].updatedAtMs)
    }
}
