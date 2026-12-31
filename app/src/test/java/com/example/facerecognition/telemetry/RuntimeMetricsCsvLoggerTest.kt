package com.example.facerecognition.telemetry

import com.example.facerecognition.ai.LivenessLabel
import com.example.facerecognition.ai.MatchResult
import com.example.facerecognition.ai.SpoofResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeMetricsCsvLoggerTest {

    @Test
    fun formatCsvRow_matchesHeaderColumnCountAndRespectsTc4() {
        val snapshot = RuntimeMetricsSnapshot(
            timestampMs = 1_767_168_000_000L,
            mode = "CAMERA",
            status = "MATCH:triệu",
            facesCount = 1,
            frameWidth = 1080,
            frameHeight = 1920,
            yunetInputSide = 320,
            bboxX = 240.5f,
            bboxY = 410.0f,
            bboxW = 290.2f,
            bboxH = 360.8f,
            zoomRatio = 1.5f,
            autoDistanceEnabled = true,
            distanceZone = "Trung",
            fovDeg = 38.2f,
            estDistanceM = 1.45f,
            lineWidth1m = 0.72f,
            lineWidthFaceM = 1.04f,
            maxRangeM = 3.60f,
            fps = 14.5,
            detectMs = 18.25,
            spoofMs = 16.40,
            embedMs = 52.10,
            matchMs = 0.12,
            sfaceBackend = "ORT-XNNPACK (FP32)",
            livenessEnabled = true,
            livenessLabel = "Real",
            livenessRealScore = 0.9412f,
            livenessThreshold = 0.55f,
            top1Id = 1L,
            top1Name = "triệu",
            top1Score = 0.7912f,
            top2Score = 0.4105f,
            margin = 0.3807f,
            thresholdT = 0.58f,
            marginM = 0.05f,
            gallerySize = 3,
            tempC = 36.2f,
            thermalMode = "COOL",
        )

        val headerCols = RuntimeMetricsCsvLogger.CSV_HEADER.split(",")
        val row = RuntimeMetricsCsvLogger.formatCsvRow(snapshot)
        val rowCols = row.split(",")

        assertEquals(RuntimeMetricsCsvLogger.CSV_COLUMNS.size, headerCols.size)
        assertEquals(headerCols.size, rowCols.size)
        assertEquals(40, headerCols.size)

        // Quy tắc TC4: tuyệt đối không chứa "%" hay "xác suất"/"độ chính xác"
        assertFalse(RuntimeMetricsCsvLogger.CSV_HEADER.contains("%"))
        assertFalse(row.contains("%"))
        assertFalse(RuntimeMetricsCsvLogger.CSV_HEADER.lowercase().contains("xác suất"))
        assertFalse(RuntimeMetricsCsvLogger.CSV_HEADER.lowercase().contains("độ chính xác"))
    }

    @Test
    fun escapeCsvField_quotesCommasAndQuotesAndStripsNewlines() {
        assertEquals("", RuntimeMetricsCsvLogger.escapeCsvField(null))
        assertEquals("triệu", RuntimeMetricsCsvLogger.escapeCsvField("triệu"))
        assertEquals("\"Nguyễn, Văn A\"", RuntimeMetricsCsvLogger.escapeCsvField("Nguyễn, Văn A"))
        assertEquals("\"A \"\"Pro\"\"\"", RuntimeMetricsCsvLogger.escapeCsvField("A \"Pro\""))
        assertEquals("Line1 Line2", RuntimeMetricsCsvLogger.escapeCsvField("Line1\nLine2"))
    }

    @Test
    fun buildSessionFileName_andResolveStatus_workForAllStates() {
        val name = RuntimeMetricsCsvLogger.buildSessionFileName("PC WEBCAM", 1_767_168_000_000L)
        assertTrue(name.startsWith("metrics_PC_WEBCAM_"))
        assertTrue(name.endsWith(".csv"))

        val spoof = SpoofResult(
            isReal = false,
            label = LivenessLabel.SCREEN,
            realScore = 0.18f,
            paperScore = 0.10f,
            screenScore = 0.72f,
            spoofMs = 15.0,
        )
        val match = MatchResult(
            isMatch = true,
            displayName = "An",
            top1Id = 1L,
            top1Name = "An",
            top1Score = 0.78f,
            top2Score = null,
            margin = null,
            matchMs = 0.1,
            thresholdT = 0.60f,
            marginM = 0.05f,
        )
        val unknown = match.copy(isMatch = false, displayName = "Unknown", top1Score = 0.42f)

        assertEquals("SPOOF(Screen)", RuntimeMetricsCsvLogger.resolveStatus(spoof, null, match))
        assertEquals("QUÁ XA", RuntimeMetricsCsvLogger.resolveStatus(null, "QUÁ XA", match))
        assertEquals("MATCH:An", RuntimeMetricsCsvLogger.resolveStatus(null, null, match))
        assertEquals("UNKNOWN", RuntimeMetricsCsvLogger.resolveStatus(null, null, unknown))
        assertEquals("NO_FACE", RuntimeMetricsCsvLogger.resolveStatus(null, null, null))
    }
}
