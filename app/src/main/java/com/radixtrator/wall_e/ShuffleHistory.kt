package com.radixtrator.wall_e

import android.content.Context
import android.content.SharedPreferences
import com.radixtrator.wall_e.data.ScreenKind
import kotlin.random.Random

/**
 * Which photos the shuffle has already shown, per kind of screen, kept on disk.
 *
 * The shuffle used to live in each wallpaper engine's memory. Android recreates engines all the
 * time (folding, rotating, the lock screen getting its own engine, the process being restarted),
 * and every new engine dealt a fresh deck with no memory of the last one, so photos came round
 * again long before the rest had been shown. Keeping the history here, shared by every engine on
 * the same kind of screen and surviving restarts, makes "no repeats until all have been shown"
 * actually hold.
 *
 * A photo counts as shown when it goes on screen ([markShown]), not when it is picked: a picked
 * photo can be preloaded and then thrown away, and marking it then would silently skip it.
 */
object ShuffleHistory {

    private const val PREFS_NAME = "shuffle_history"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun key(kind: ScreenKind) = "shown_${kind.name.lowercase()}"

    @Synchronized
    fun shown(context: Context, kind: ScreenKind): Set<String> =
        prefs(context).getStringSet(key(kind), null)?.toSet() ?: emptySet()

    /**
     * Records [uri] as shown on [kind] screens. Entries for photos no longer in [images] are
     * dropped, so a removed album does not keep the history growing forever.
     */
    @Synchronized
    fun markShown(context: Context, kind: ScreenKind, uri: String, images: Collection<String>) {
        val current = shown(context, kind)
        if (uri in current) return
        val imageSet = images.toHashSet()
        val updated = current.filterTo(HashSet()) { it in imageSet }
        updated.add(uri)
        // A full round is complete: start the next one, still counting this photo as shown so
        // the new round cannot open with it.
        if (imageSet.isNotEmpty() && imageSet.all { it in updated }) {
            updated.clear()
            updated.add(uri)
        }
        prefs(context).edit().putStringSet(key(kind), updated).apply()
    }
}

/**
 * Picks the next photo for the shuffle: one not yet [shown] in this round, never [current] or
 * anything in [exclude] (photos this engine has already picked but not shown yet).
 *
 * When everything has been shown, starts over, still avoiding [current] so a new round does not
 * repeat the photo already on screen. Returns null only for an empty [images].
 */
internal fun pickShuffled(
    images: List<String>,
    shown: Set<String>,
    current: String?,
    exclude: Set<String> = emptySet(),
    random: Random = Random.Default
): String? {
    if (images.isEmpty()) return null
    val fresh = images.filter { it !in shown && it != current && it !in exclude }
    if (fresh.isNotEmpty()) return fresh[random.nextInt(fresh.size)]
    // Round finished (or only reserved photos left): any photo except the one on screen.
    val any = images.filter { it != current && it !in exclude }.ifEmpty {
        images.filter { it != current }
    }.ifEmpty { images }
    return any[random.nextInt(any.size)]
}
