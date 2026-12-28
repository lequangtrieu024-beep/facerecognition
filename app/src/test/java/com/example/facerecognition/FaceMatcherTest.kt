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

    @Test
    fun multiTemplatePerson_matchesBestPoseByMaxCosine() {
        val straight = FaceMatcher.l2Normalize(floatArrayOf(1f, 0f, 0f))
        val turned = FaceMatcher.l2Normalize(floatArrayOf(0.2f, 0.98f, 0f))
        val gallery = listOf(
            GalleryTemplate(1L, "An", straight, templates = listOf(straight, turned)),
            GalleryTemplate(2L, "Binh", FaceMatcher.l2Normalize(floatArrayOf(0f, 0f, 1f)))
        )
        val qTurned = FaceMatcher.l2Normalize(floatArrayOf(0.25f, 0.96f, 0f))
        val res = FaceMatcher.match(qTurned, gallery, config)
        assertTrue(res.isMatch)
        assertEquals("An", res.displayName)
        assertTrue(res.top1Score > 0.95f)
    }

    @Test
    fun embeddingConverter_roundTripsMultiTemplateAndLegacySingle() {
        val samples = List(5) { idx ->
            FloatArray(EmbeddingConverter.EMBEDDING_DIM) { dim ->
                if (dim == idx) 1f else 0f
            }
        }
        val packed = EmbeddingConverter.toByteArrayList(samples)
        val unpacked = EmbeddingConverter.toTemplates(packed)
        assertEquals(5, unpacked.size)
        assertEquals(1f, FaceMatcher.cosineSimilarity(samples[3], unpacked[3]), 1e-5f)

        val legacyBytes = EmbeddingConverter.toByteArray(samples[0])
        val legacyUnpacked = EmbeddingConverter.toTemplates(legacyBytes)
        assertEquals(1, legacyUnpacked.size)
        assertEquals(1f, FaceMatcher.cosineSimilarity(samples[0], legacyUnpacked[0]), 1e-5f)
    }
}