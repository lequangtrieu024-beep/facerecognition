package com.example.facerecognition.enrollment

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.io.ByteArrayOutputStream
import kotlin.math.max
import com.example.facerecognition.ai.DetectResult
import com.example.facerecognition.ai.FaceBox
import com.example.facerecognition.ai.FaceMatcher
import com.example.facerecognition.ai.SFaceEmbedder
import com.example.facerecognition.ai.YuNetLiveDetector

data class ImageEnrollResult(
    val embeddings: List<FloatArray>,
    val totalSelected: Int,
    val failedCount: Int,
    val avatarJpeg: ByteArray? = null,
)

/**
 * Cắt ảnh khuôn mặt vuông gọn (96x96 JPEG ~3-5 KB) để hiển thị ảnh đại diện trong Danh bạ Room DB.
 */
fun cropFaceThumbnailJpeg(
    bgrMat: Mat,
    face: FaceBox,
    sizePx: Int = 96,
): ByteArray? {
    val srcW = bgrMat.cols()
    val srcH = bgrMat.rows()
    if (srcW < 8 || srcH < 8 || face.width < 4f || face.height < 4f) return null

    // Phóng nhẹ 1.35x quanh tâm khuôn mặt để giữ đủ tóc/cằm cân đối
    val side = max(face.width, face.height) * 1.35f
    val cx = face.x + face.width / 2f
    val cy = face.y + face.height / 2f
    val left = (cx - side / 2f).toInt().coerceIn(0, (srcW - 2).coerceAtLeast(0))
    val top = (cy - side / 2f).toInt().coerceIn(0, (srcH - 2).coerceAtLeast(0))
    val right = (cx + side / 2f).toInt().coerceIn(left + 1, srcW)
    val bottom = (cy + side / 2f).toInt().coerceIn(top + 1, srcH)
    val w = right - left
    val h = bottom - top
    if (w < 8 || h < 8) return null

    val crop = bgrMat.submat(Rect(left, top, w, h))
    val resizedBgr = Mat()
    val resizedRgba = Mat()
    var bmp: Bitmap? = null
    return try {
        Imgproc.resize(crop, resizedBgr, Size(sizePx.toDouble(), sizePx.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
        Imgproc.cvtColor(resizedBgr, resizedRgba, Imgproc.COLOR_BGR2RGBA)
        bmp = createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(resizedRgba, bmp)
        val out = ByteArrayOutputStream(4096)
        bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
        out.toByteArray()
    } catch (e: Exception) {
        Log.w("FaceThumb", "Could not crop avatar thumbnail", e)
        null
    } finally {
        bmp?.recycle()
        resizedRgba.release()
        resizedBgr.release()
        crop.release()
    }
}

object ImageSampleEnroller {
    private const val MAX_IMAGE_SIDE = 1080

    suspend fun extractFromUris(
        context: Context,
        uris: List<Uri>,
    ): ImageEnrollResult = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) {
            return@withContext ImageEnrollResult(emptyList(), 0, 0, null)
        }

        val detector = YuNetLiveDetector(context)
        val embedder = SFaceEmbedder(context)
        val embeddings = ArrayList<FloatArray>(uris.size)
        var avatarJpeg: ByteArray? = null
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
                        if (emb.embedding.isNotEmpty()) {
                            embeddings.add(FaceMatcher.l2Normalize(emb.embedding))
                            if (avatarJpeg == null) {
                                avatarJpeg = cropFaceThumbnailJpeg(result.bgrMat, result.faces[0])
                            }
                        } else {
                            failed++
                        }
                    } else {
                        failed++
                    }
                } catch (e: Exception) {
                    Log.e("ImageEnroll", "Failed processing image $uri", e)
                    failed++
                } finally {
                    detectResult?.releaseRows()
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
            avatarJpeg = avatarJpeg,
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
