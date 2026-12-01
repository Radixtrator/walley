package com.radixtrator.wall_e.data

import android.content.Context

/** Keeps rules' album lists in step with album deletes (and their Undo). */
object AlbumReferences {

    /** Which rules referred to a deleted album, so Undo can put the references back. */
    data class Refs(val locationRuleIds: Set<Long>, val timeRuleIds: Set<Long>) {
        fun isEmpty() = locationRuleIds.isEmpty() && timeRuleIds.isEmpty()
    }

    /** Drops [albumId] from every rule and reports which rules had it. */
    fun removeFromRules(context: Context, albumId: Long): Refs {
        var locationIds = emptySet<Long>()
        AppStore.updateLocationRules(context) { rules ->
            locationIds = rules.filter { albumId in it.albumIds }.map { it.id }.toSet()
            withoutAlbum(rules, albumId, { it.albumIds }) { rule, ids -> rule.copy(albumIds = ids) }
        }
        var timeIds = emptySet<Long>()
        AppStore.updateTimeRules(context) { rules ->
            timeIds = rules.filter { albumId in it.albumIds }.map { it.id }.toSet()
            withoutAlbum(rules, albumId, { it.albumIds }) { rule, ids -> rule.copy(albumIds = ids) }
        }
        return Refs(locationIds, timeIds)
    }

    /** Re-adds [albumId] to the rules in [refs] that still exist. */
    fun restoreToRules(context: Context, albumId: Long, refs: Refs) {
        if (refs.isEmpty()) return
        AppStore.updateLocationRules(context) { rules ->
            withAlbum(rules, albumId, refs.locationRuleIds, { it.id }, { it.albumIds }) { rule, ids ->
                rule.copy(albumIds = ids)
            }
        }
        AppStore.updateTimeRules(context) { rules ->
            withAlbum(rules, albumId, refs.timeRuleIds, { it.id }, { it.albumIds }) { rule, ids ->
                rule.copy(albumIds = ids)
            }
        }
    }

    internal fun <R> withoutAlbum(
        rules: List<R>,
        albumId: Long,
        albumIds: (R) -> List<Long>,
        copy: (R, List<Long>) -> R
    ): List<R> = rules.map { rule ->
        val ids = albumIds(rule)
        if (albumId in ids) copy(rule, ids.filterNot { it == albumId }) else rule
    }

    internal fun <R> withAlbum(
        rules: List<R>,
        albumId: Long,
        ruleIds: Set<Long>,
        ruleId: (R) -> Long,
        albumIds: (R) -> List<Long>,
        copy: (R, List<Long>) -> R
    ): List<R> = rules.map { rule ->
        val ids = albumIds(rule)
        if (ruleId(rule) in ruleIds && albumId !in ids) copy(rule, ids + albumId) else rule
    }
}
