package com.example.facerecognition

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import kotlin.math.max

data class ImageEnrollResult(
    val embeddings: List<FloatArray>,
    val totalSelected: Int,
    val failedCount: Int,
)

object ImageSampleEnroller {
    private const val MAX_IMAGE_SIDE = 1080

    suspend fun extractFromUris(
        context: Context,
        uris: List<Uri>,
    ): ImageEnrollResult = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) {
            return@withContext ImageEnrollResult(emptyList(), 0, 0)
        }

        val detector = YuNetLiveDetector(context)
        val embedder = SFaceEmbedder(context)
        val embeddings = ArrayList<FloatArray>(uris.size)
        var failed = 0

        try {
            for (uri in uris) {
                val bitmap = decodeSoftwareBitmap(context, uri)
                if (bitmap == null) {
                    failed++
                    continue
                }

                val rgbaMat = Mat()
                val bgrMat = Mat()
                var detectResult: DetectResult? = null
                try {
                    Utils.bitmapToMat(bitmap, rgbaMat)
                    Imgproc.cvtColor(rgbaMat, bgrMat, Imgproc.COLOR_RGBA2BGR)

                    val result = detector.detectBgr(bgrMat)
                    detectResult = result

                    if (result.faces.isNotEmpty() && result.bgrMat != null && result.firstFaceRow != null) {
                        val emb = embedder.extract(result.bgrMat, result.firstFaceRow)
                        embeddings.add(FaceMatcher.l2Normalize(emb.embedding))
                    } else {
                        failed++
                    }
                } catch (e: Exception) {
                    Log.e("ImageEnroll", "Failed processing image $uri", e)
                    failed++
                } finally {
                    detectResult?.firstFaceRow?.release()
                    bgrMat.release()
                    rgbaMat.release()
                    bitmap.recycle()
                }
            }
        } finally {
            detector.release()
            embedder.release()
        }

        ImageEnrollResult(
            embeddings = embeddings,
            totalSelected = uris.size,
            failedCount = failed,
        )
    }

    private fun decodeSoftwareBitmap(context: Context, uri: Uri): Bitmap? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width
                    val h = info.size.height
                    val longest = max(w, h)
                    if (longest > MAX_IMAGE_SIDE) {
                        val scale = MAX_IMAGE_SIDE.toFloat() / longest.toFloat()
                        decoder.setTargetSize(
                            (w * scale).toInt().coerceAtLeast(1),
                            (h * scale).toInt().coerceAtLeast(1),
                        )
                    }
                }
                if (decoded.config != Bitmap.Config.ARGB_8888) {
                    val converted = decoded.copy(Bitmap.Config.ARGB_8888, false)
                    decoded.recycle()
                    converted
                } else {
                    decoded
                }
            } else {
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, boundsOpts)
                }
                var sampleSize = 1
                val longest = max(boundsOpts.outWidth, boundsOpts.outHeight)
                while (longest / sampleSize > MAX_IMAGE_SIDE) {
                    sampleSize *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, decodeOpts)
                }
            }
        } catch (e: Exception) {
            Log.e("ImageEnroll", "Failed decoding bitmap from $uri", e)
            null
        }
    }
}
