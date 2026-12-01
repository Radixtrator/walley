package com.radixtrator.wall_e.data

data class Album(
    val id: Long,
    val name: String,
    val imageUris: List<String> = emptyList(),
    val isInSlideshow: Boolean = false,
    val folderUri: String? = null,  // Store folder URI for refreshing
    /** Which screen(s) of a foldable this album's photos appear on. */
    val screen: AlbumScreen = AlbumScreen.BOTH
)

/** On a foldable: show an album on the main (inner) screen, the cover screen, or both. */
enum class AlbumScreen {
    BOTH, MAIN, COVER;

    fun matches(kind: ScreenKind): Boolean = when (this) {
        BOTH -> true
        MAIN -> kind == ScreenKind.MAIN
        COVER -> kind == ScreenKind.COVER
    }
}

/** The kind of screen a wallpaper engine is drawing on. Non-foldables only ever have MAIN. */
enum class ScreenKind { MAIN, COVER }
