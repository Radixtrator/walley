package com.radixtrator.wall_e.data

import org.junit.Assert.assertEquals
import org.junit.Test

class AlbumReferencesTest {

    private fun rule(id: Long, vararg albums: Long) =
        LocationRule(id, "r$id", 1.0, 2.0, true, albums.toList())

    private fun prune(rules: List<LocationRule>, albumId: Long) =
        AlbumReferences.withoutAlbum(rules, albumId, { it.albumIds }) { r, ids -> r.copy(albumIds = ids) }

    private fun restore(rules: List<LocationRule>, albumId: Long, ruleIds: Set<Long>) =
        AlbumReferences.withAlbum(rules, albumId, ruleIds, { it.id }, { it.albumIds }) { r, ids ->
            r.copy(albumIds = ids)
        }

    @Test
    fun `deleting an album removes it from every rule`() {
        val pruned = prune(listOf(rule(1, 5, 6), rule(2, 6), rule(3, 7)), 6)
        assertEquals(listOf(listOf(5L), emptyList(), listOf(7L)), pruned.map { it.albumIds })
    }

    @Test
    fun `undo puts the album back only into the rules that had it`() {
        val restored = restore(listOf(rule(1, 5), rule(2), rule(3, 7)), 6, setOf(1L, 2L))
        assertEquals(listOf(listOf(5L, 6L), listOf(6L), listOf(7L)), restored.map { it.albumIds })
    }

    @Test
    fun `undo does not duplicate an album id`() {
        val restored = restore(listOf(rule(1, 6)), 6, setOf(1L))
        assertEquals(listOf(6L), restored.single().albumIds)
    }
}
