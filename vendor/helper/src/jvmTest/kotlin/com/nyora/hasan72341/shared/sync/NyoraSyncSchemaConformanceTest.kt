package com.nyora.hasan72341.shared.sync

import com.nyora.hasan72341.shared.scrobbling.ScrobblingStatus
import kotlinx.serialization.KSerializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The helper's wire rows against the generated sync contract (NyoraSyncSchema.kt, from
 * nyora-engine/sync/nyora-sync.schema.json). The server silently drops a field it does not know and
 * rejects a row without its full key, so either drift loses data without any error.
 */
class NyoraSyncSchemaConformanceTest {
    private val rows: Map<String, KSerializer<*>> = mapOf(
        NyoraSyncSchema.MANGA to NyoraSync.SbManga.serializer(),
        NyoraSyncSchema.FAVOURITE to NyoraSync.SbFavourite.serializer(),
        NyoraSyncSchema.HISTORY to NyoraSync.SbHistory.serializer(),
        NyoraSyncSchema.BOOKMARK to NyoraSync.SbBookmark.serializer(),
        NyoraSyncSchema.CATEGORY to NyoraSync.SbCategory.serializer(),
        NyoraSyncSchema.MANGA_CATEGORY to NyoraSync.SbMangaCategory.serializer(),
        NyoraSyncSchema.UPDATE to NyoraSync.SbUpdate.serializer(),
        NyoraSyncSchema.SOURCE_PREFS to NyoraSync.SbSourcePref.serializer(),
        NyoraSyncSchema.MANGA_PREFS to NyoraSync.SbMangaPrefs.serializer(),
        NyoraSyncSchema.TRACKING to NyoraSync.SbTracking.serializer(),
    )

    @Test
    fun everyWireFieldIsAServerColumnAndEveryKeyIsSent() {
        for ((name, serializer) in rows) {
            val table = NyoraSyncSchema.table(name)
            val fields = (0 until serializer.descriptor.elementsCount).map(serializer.descriptor::getElementName).filter { it != "user_id" }
            val unknown = fields - table.columns.toSet()
            assertTrue(unknown.isEmpty(), "$name sends fields the server drops: $unknown")
            val missingKey = table.key - fields.toSet()
            assertTrue(missingKey.isEmpty(), "$name rows lack key columns: $missingKey")
            assertEquals(table.tombstone, "deleted_at" in fields, "$name tombstone support must match the schema")
        }
    }

    @Test
    fun theHelperSyncsEveryTableButExtensionRepos() {
        assertEquals(NyoraSyncSchema.TABLES.map { it.name } - NyoraSyncSchema.EXTENSION_REPOS, rows.keys.toList())
    }

    @Test
    fun trackingStatusesAreTheContractsStatuses() {
        assertEquals(NyoraTrackingStatus.entries.map { it.name to it.sync }, ScrobblingStatus.entries.map { it.name to it.canonical })
        assertEquals(NyoraTrackingStatus.READING, NyoraTrackingStatus.fromMal("reading"))
        assertEquals(NyoraTrackingStatus.RE_READING, NyoraTrackingStatus.fromMal("reading", rereading = true))
    }
}
