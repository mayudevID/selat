package com.ppm.selat.core.domain

import com.ppm.selat.core.domain.model.CatalogCarImage
import com.ppm.selat.core.domain.model.CatalogGallery
import org.junit.Assert.assertEquals
import org.junit.Test

class CatalogGalleryTest {
    @Test fun `gallery is ordered by sort order then id and starts at primary`() {
        val images = listOf(
            CatalogCarImage("b", "b", 1, true),
            CatalogCarImage("a", "a", 1, false),
            CatalogCarImage("z", "z", 0, false),
        )
        val ordered = CatalogGallery.ordered(images)
        assertEquals(listOf("z", "a", "b"), ordered.map { it.id })
        assertEquals(2, CatalogGallery.primaryIndex(ordered))
    }

    @Test fun `first ordered image is fallback primary when none is flagged`() {
        val ordered = CatalogGallery.ordered(listOf(
            CatalogCarImage("later", "", 2, false),
            CatalogCarImage("first", "", 1, false),
        ))
        assertEquals(0, CatalogGallery.primaryIndex(ordered))
        assertEquals("first", ordered[CatalogGallery.primaryIndex(ordered)].id)
    }
}
