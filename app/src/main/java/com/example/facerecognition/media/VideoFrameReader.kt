package com.example.facerecognition.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.util.Log
import android.view.Surface
import android.view.TextureView
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

/**
 * Phát video mượt bằng bộ giải mã phần cứng MediaPlayer + TextureView (30–60 FPS),
 * thay thế hoàn toàn MediaMetadataRetriever.OPTION_CLOSEST (vốn phải tua lại từ keyframe mỗi khung).
 */
class VideoPlayerController(
    private val context: Context,
    private val onVideoSizeChanged: (width: Int, height: Int) -> Unit,
    private val onError: (String) -> Unit,
) {
    private var mediaPlayer: MediaPlayer? = null
    private var surface: Surface? = null
    private var attachedTextureView: TextureView? = null
    private var currentUri: Uri? = null
    private var isPrepared = false
    private var isPaused = false

    val frameSequence = AtomicLong(0L)

    fun attachTextureView(textureView: TextureView, videoUri: Uri) {
        attachedTextureView = textureView
        textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                surface?.release()
                surface = Surface(st)
                startOrResetPlayer(videoUri)
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = Unit

            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                releasePlayer()
                surface?.release()
                surface = null
                return true
            }

            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                frameSequence.incrementAndGet()
            }
        }

        if (textureView.isAvailable && textureView.surfaceTexture != null) {
            if (surface == null) {
                surface = Surface(textureView.surfaceTexture)
            }
            startOrResetPlayer(videoUri)
        }
    }

    fun updateUri(videoUri: Uri) {
        if (currentUri == videoUri) return
        if (surface != null) {
            startOrResetPlayer(videoUri)
        } else {
            currentUri = videoUri
        }
    }

    fun setPaused(paused: Boolean) {
        isPaused = paused
        val player = mediaPlayer ?: return
        if (!isPrepared) return
        try {
            if (paused && player.isPlaying) {
                player.pause()
            } else if (!paused && !player.isPlaying) {
                player.start()
            }
        } catch (e: Exception) {
            Log.w("VideoMode", "Failed to toggle MediaPlayer pause=$paused", e)
        }
    }

    /**
     * Chụp nhanh khung hình đã được GPU giải mã trực tiếp vào bitmap tái sử dụng (không cấp phát mới).
     * Gọi trên Main thread.
     */
    fun captureFrameInto(target: Bitmap): Boolean {
        val tv = attachedTextureView ?: return false
        if (!tv.isAvailable || !isPrepared || tv.width <= 0 || tv.height <= 0) return false
        return try {
            tv.getBitmap(target)
            true
        } catch (e: Exception) {
            Log.w("VideoMode", "getBitmap failed", e)
            false
        }
    }

    private fun startOrResetPlayer(videoUri: Uri) {
        releasePlayer()
        currentUri = videoUri
        val targetSurface = surface ?: return

        try {
            val player = MediaPlayer().apply {
                setDataSource(context, videoUri)
                setSurface(targetSurface)
                isLooping = true
                setVolume(0f, 0f)
                setOnVideoSizeChangedListener { _, w, h ->
                    if (w > 0 && h > 0) {
                        onVideoSizeChanged(w, h)
                    }
                }
                setOnPreparedListener { mp ->
                    isPrepared = true
                    if (mp.videoWidth > 0 && mp.videoHeight > 0) {
                        onVideoSizeChanged(mp.videoWidth, mp.videoHeight)
                    }
                    if (!isPaused) {
                        mp.start()
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        mp.seekTo(0L, MediaPlayer.SEEK_CLOSEST)
                    }
                }
                setOnErrorListener { _, what, extra ->
                    isPrepared = false
                    onError("Không phát được video (what=$what, extra=$extra)")
                    true
                }
                prepareAsync()
            }
            mediaPlayer = player
        } catch (e: Exception) {
            Log.e("VideoMode", "Failed to initialize MediaPlayer", e)
            onError(e.message ?: "Lỗi mở video")
        }
    }

    private fun releasePlayer() {
        isPrepared = false
        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {
        }
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
    }

    fun release() {
        releasePlayer()
        surface?.release()
        surface = null
        attachedTextureView = null
    }
}

fun computeScaledVideoSize(videoWidth: Int, videoHeight: Int, maxSide: Int = 480): Pair<Int, Int> {
    if (videoWidth <= 0 || videoHeight <= 0) return maxSide to maxSide
    val longest = max(videoWidth, videoHeight)
    return if (longest <= maxSide) {
        videoWidth to videoHeight
    } else {
        val scale = maxSide.toFloat() / longest.toFloat()
        (videoWidth * scale).toInt().coerceAtLeast(1) to (videoHeight * scale).toInt().coerceAtLeast(1)
    }
}
