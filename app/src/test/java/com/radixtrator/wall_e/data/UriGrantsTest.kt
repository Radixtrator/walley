package com.radixtrator.wall_e.data

import org.junit.Assert.assertEquals
import org.junit.Test

class UriGrantsTest {

    private val tree = "content://docs/tree/primary%3APictures"
    private val treeImage = "$tree/document/primary%3APictures%2Fa.jpg"
    private val single = "content://docs/document/image%3A42"
    private val otherTree = "content://docs/tree/primary%3AOld"

    @Test
    fun `grants still used by an album are kept`() {
        val albums = listOf(
            Album(1, "a", imageUris = listOf(treeImage), folderUri = tree),
            Album(2, "b", imageUris = listOf(single))
        )
        assertEquals(emptyList<String>(), UriGrants.unreferenced(listOf(tree, single), albums))
    }

    @Test
    fun `a tree is kept while any photo inside it is still used, even without the folder link`() {
        val albums = listOf(Album(1, "a", imageUris = listOf(treeImage)))
        assertEquals(emptyList<String>(), UriGrants.unreferenced(listOf(tree), albums))
    }

    @Test
    fun `removed photos and replaced folders are released`() {
        val albums = listOf(Album(1, "a", imageUris = listOf(treeImage), folderUri = tree))
        assertEquals(listOf(single, otherTree), UriGrants.unreferenced(listOf(tree, single, otherTree), albums))
    }

    @Test
    fun `prefix of another tree does not count as a reference`() {
        val albums = listOf(Album(1, "a", imageUris = listOf("${tree}2/document/x")))
        assertEquals(listOf(tree), UriGrants.unreferenced(listOf(tree), albums))
    }
}
