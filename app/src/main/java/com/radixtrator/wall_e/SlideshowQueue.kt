package com.radixtrator.wall_e

import android.content.Context
import com.radixtrator.wall_e.data.ScreenKind
import kotlin.random.Random

/**
 * The order one kind of screen plays its images in.
 *
 * Shuffle works in rounds: every image is shown once, in random order, before any repeats. The
 * round lives here rather than in a wallpaper engine because engines do not last. Samsung
 * recreates them routinely and runs two on the same screen, and the process is killed in the
 * background. When each engine dealt its own in-memory deck, every new engine started a fresh
 * shuffle, so some pictures came round again while others were never reached.
 *
 * So there is one queue per kind of screen, shared by every engine on it, and its progress is
 * saved. A round is tracked as the set of images already shown, not as a dealt deck, which
 * survives album edits: a new image is simply not shown yet, and a removed one drops out.
 *
 * The image due next is chosen once and kept ([peek]) until it is actually shown
 * ([markShown]), so a preload decoding it ahead of time never consumes a slot by itself.
 */
class SlideshowQueue(
    private val store: Store,
    private val random: Random = Random.Default
) {

    /** What is kept across restarts. */
    data class Saved(
        val seen: Set<String> = emptySet(),
        val upNext: String? = null,
        val lastShown: String? = null
    )

    interface Store {
        fun load(): Saved
        fun save(saved: Saved)
    }

    private var pool: List<String> = emptyList()
    private val seen: MutableSet<String>
    private var upNext: String?
    private var lastShown: String?

    init {
        val saved = store.load()
        seen = saved.seen.toMutableSet()
        upNext = saved.upNext
        lastShown = saved.lastShown
    }

    /**
     * Sets the images this screen plays, in album order, and returns whether they changed.
     *
     * Every engine on the screen calls this with the same list, so only the first call after a
     * change returns true. [known] is every image in every album: progress through albums that
     * are switched off for now is kept for when they come back, and only images that no longer
     * exist anywhere are forgotten.
     */
    @Synchronized
    fun setImages(images: List<String>, known: Set<String>): Boolean {
        val distinct = images.distinct()
        if (distinct == pool) return false
        pool = distinct
        val pruned = seen.retainAll(known)
        val staleNext = upNext != null && upNext !in pool
        if (staleNext) upNext = null
        if (pruned || staleNext) save()
        return true
    }

    /**
     * Counts [uri], already on screen, as shown when nothing has been recorded yet — the first
     * run after an update — so the picture that is up is not dealt again straight away.
     */
    @Synchronized
    fun adoptOnScreen(uri: String) {
        if (lastShown == null) markShown(uri)
    }

    @Synchronized
    fun contains(uri: String): Boolean = uri in pool

    /** The image due next, without using it up; null when there is nothing to show. */
    @Synchronized
    fun peek(randomOrder: Boolean): String? {
        if (pool.isEmpty()) return null
        if (!randomOrder) return nextInAlbumOrder()

        upNext?.let { if (it in pool && it !in seen) return it }

        var candidates = pool.filter { it !in seen && it != lastShown }
        if (candidates.isEmpty()) {
            // Round over: every image here has been shown. Images from albums that are off
            // keep their place in their own round.
            seen.removeAll(pool.toSet())
            // Don't open the new round with the picture that is already up.
            candidates = pool.filter { it != lastShown }.ifEmpty { pool }
        }
        val pick = candidates[random.nextInt(candidates.size)]
        upNext = pick
        save()
        return pick
    }

    /** Records that [uri] went up on screen (or could not be read, and was passed over). */
    @Synchronized
    fun markShown(uri: String) {
        seen.add(uri)
        lastShown = uri
        if (upNext == uri) upNext = null
        save()
    }

    /** Forgets the image picked for next, e.g. when the order setting changes. */
    @Synchronized
    fun repick() {
        if (upNext == null) return
        upNext = null
        save()
    }

    private fun nextInAlbumOrder(): String {
        val index = lastShown?.let { pool.indexOf(it) } ?: -1
        return pool[(index + 1) % pool.size]
    }

    private fun save() = store.save(Saved(seen.toSet(), upNext, lastShown))

    /** Keeps each screen kind's queue in its own keys of one prefs file. */
    private class PrefsStore(context: Context, kind: ScreenKind) : Store {
        private val prefs = context.applicationContext
            .getSharedPreferences("slideshow_queue", Context.MODE_PRIVATE)
        private val suffix = kind.name.lowercase()

        override fun load() = Saved(
            seen = prefs.getStringSet("seen_$suffix", null)?.toSet() ?: emptySet(),
            upNext = prefs.getString("up_next_$suffix", null),
            lastShown = prefs.getString("last_shown_$suffix", null)
        )

        override fun save(saved: Saved) {
            prefs.edit()
                .putStringSet("seen_$suffix", saved.seen)
                .putString("up_next_$suffix", saved.upNext)
                .putString("last_shown_$suffix", saved.lastShown)
                .apply()
        }
    }

    companion object {
        private val queues = mutableMapOf<ScreenKind, SlideshowQueue>()

        /** The one queue for [kind] screens in this process. */
        fun forScreen(context: Context, kind: ScreenKind): SlideshowQueue = synchronized(queues) {
            queues.getOrPut(kind) { SlideshowQueue(PrefsStore(context, kind)) }
        }
    }
}
