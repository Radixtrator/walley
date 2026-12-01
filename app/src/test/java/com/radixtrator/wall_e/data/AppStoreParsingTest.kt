package com.radixtrator.wall_e.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppStoreParsingTest {

    @Test
    fun `missing location rule fields get their defaults, not zero or false`() {
        // Shape of a rule saved before radiusMeters / isEnabled existed.
        val json = """[{"id":1,"locationName":"Home","latitude":52.5,"longitude":13.4,
            "triggerOnArrive":true,"albumIds":[7]}]"""
        val rule = AppStore.parseLocationRules(json)!!.single()
        assertEquals(AppStore.DEFAULT_RADIUS_METERS, rule.radiusMeters)
        assertTrue(rule.isEnabled)
    }

    @Test
    fun `zero radius is replaced so geofence building cannot throw`() {
        val json = """[{"id":1,"locationName":"x","latitude":1.0,"longitude":2.0,"albumIds":[],"radiusMeters":0}]"""
        assertEquals(AppStore.DEFAULT_RADIUS_METERS, AppStore.parseLocationRules(json)!!.single().radiusMeters)
    }

    @Test
    fun `missing time rule days default to every day`() {
        val json = """[{"id":2,"ruleName":"Night","startHour":22,"startMinute":0,"endHour":6,"endMinute":0,"albumIds":[1]}]"""
        val rule = AppStore.parseTimeRules(json)!!.single()
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7), rule.daysOfWeek)
        assertTrue(rule.isEnabled)
    }

    @Test
    fun `album with null image list loads as empty and duplicates are dropped`() {
        assertEquals(emptyList<String>(), AppStore.parseAlbums("""[{"id":3,"name":"A"}]""")!!.single().imageUris)
        assertEquals(listOf("a", "b"), AppStore.parseAlbums("""[{"id":3,"name":"A","imageUris":["a","b","a",null]}]""")!!.single().imageUris)
    }

    @Test
    fun `literal null from an earlier restore bug reads as empty`() {
        assertEquals(emptyList<Album>(), AppStore.parseAlbums("null"))
    }

    @Test
    fun `non-list json is rejected rather than read as empty`() {
        assertNull(AppStore.parseAlbums("""{"foo":1}"""))
        assertNull(AppStore.parseAlbums("not json"))
    }

    @Test
    fun `restored blur strength snaps to the slider step`() {
        assertEquals(45, BackupSettingsDto(blurStrength = 47).toSettings().blurStrength)
        assertEquals(100, BackupSettingsDto(blurStrength = 500).toSettings().blurStrength)
    }

    @Test
    fun `album screen target round-trips and defaults to both`() {
        assertEquals(AlbumScreen.BOTH, AppStore.parseAlbums("""[{"id":1,"name":"A"}]""")!!.single().screen)
        assertEquals(AlbumScreen.COVER, AppStore.parseAlbums("""[{"id":1,"name":"A","screen":"COVER"}]""")!!.single().screen)
        assertEquals(AlbumScreen.BOTH, AppStore.parseAlbums("""[{"id":1,"name":"A","screen":"bogus"}]""")!!.single().screen)
        val json = com.google.gson.Gson().toJson(listOf(Album(2, "B", screen = AlbumScreen.MAIN)))
        assertEquals(AlbumScreen.MAIN, AppStore.parseAlbums(json)!!.single().screen)
    }
}
