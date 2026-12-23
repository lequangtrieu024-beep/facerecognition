package com.example.facerecognition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceMatcherTest {

    private val config = MatchConfig(thresholdT = 0.50f, marginM = 0.10f, useMargin = true)

    @Test
    fun emptyGallery_returnsUnknown() {
        val q = FaceMatcher.l2Normalize(floatArrayOf(1f, 0f, 0f))
        val res = FaceMatcher.match(q, emptyList(), config)
        assertFalse(res.isMatch)
        assertEquals("Unknown", res.displayName)
        assertNull(res.top2Score)
        assertNull(res.margin)
    }

    @Test
    fun singlePerson_aboveThreshold_ignoresMarginAndMatches() {
        val gallery = listOf(
            GalleryTemplate(1L, "An", FaceMatcher.l2Normalize(floatArrayOf(1f, 0f, 0f)))
        )
        val q = FaceMatcher.l2Normalize(floatArrayOf(0.9f, 0.2f, 0f))
        val res = FaceMatcher.match(q, gallery, config)
        assertTrue(res.isMatch)
        assertEquals("An", res.displayName)
        assertNull(res.margin)
    }

    @Test
    fun twoPeople_aboveThresholdAndMargin_matchesTop1() {
        val gallery = listOf(
            GalleryTemplate(1L, "An", FaceMatcher.l2Normalize(floatArrayOf(1f, 0f, 0f))),
            GalleryTemplate(2L, "Binh", FaceMatcher.l2Normalize(floatArrayOf(0f, 1f, 0f)))
        )
        val q = FaceMatcher.l2Normalize(floatArrayOf(0.95f, 0.1f, 0f))
        val res = FaceMatcher.match(q, gallery, config)
        assertTrue(res.isMatch)
        assertEquals("An", res.displayName)
        assertTrue((res.margin ?: 0f) >= config.marginM)
    }

    @Test
    fun twoPeople_aboveThresholdButSmallMargin_returnsUnknown() {
        val gallery = listOf(
            GalleryTemplate(1L, "An", FaceMatcher.l2Normalize(floatArrayOf(1f, 0f, 0f))),
            GalleryTemplate(2L, "Binh", FaceMatcher.l2Normalize(floatArrayOf(0.98f, 0.1f, 0f)))
        )
        val q = FaceMatcher.l2Normalize(floatArrayOf(1f, 0.05f, 0f))
        val res = FaceMatcher.match(q, gallery, config)
        assertFalse(res.isMatch)
        assertEquals("Unknown", res.displayName)
    }

    @Test
    fun belowThreshold_returnsUnknown() {
        val gallery = listOf(
            GalleryTemplate(1L, "An", FaceMatcher.l2Normalize(floatArrayOf(1f, 0f, 0f)))
        )
        val q = FaceMatcher.l2Normalize(floatArrayOf(0f, 1f, 0f)) // orthogonal -> cosine = 0
        val res = FaceMatcher.match(q, gallery, config)
        assertFalse(res.isMatch)
        assertEquals("Unknown", res.displayName)
    }
}