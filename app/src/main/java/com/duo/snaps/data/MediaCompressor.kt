package com.duo.snaps.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.annotation.OptIn
import androidx.exifinterface.media.ExifInterface
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.min

/** On-device compression done BEFORE upload so cloud storage stays tiny. */
object MediaCompressor {
    private const val MAX_WIDTH = 1080
    private const val TARGET_BYTES = 300 * 1024
    private const val VIDEO_BITRATE = 2_500_000
    private const val MAX_VIDEO_MS = 15_000L

    /** Resize to <=1080px wide, WebP/JPEG @ 80% (lowered stepwise until < 300 KB). */
    suspend fun compressImage(ctx: Context, uri: Uri): File = withContext(Dispatchers.IO) {
        val cr = ctx.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= MAX_WIDTH) sample *= 2

        val decoded = cr.openInputStream(uri)!!.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("Could not decode image")

        val rotation = cr.openInputStream(uri)!!.use { ExifInterface(it).rotationDegrees }
        val rotatedWidth = if (rotation == 90 || rotation == 270) decoded.height else decoded.width
        val scale = min(1f, MAX_WIDTH.toFloat() / rotatedWidth)
        val matrix = Matrix().apply { postRotate(rotation.toFloat()); postScale(scale, scale) }
        val bmp = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)

        val webp = Build.VERSION.SDK_INT >= 30
        val format = if (webp) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.JPEG
        var quality = 80
        var bytes: ByteArray
        do {
            val out = ByteArrayOutputStream()
            bmp.compress(format, quality, out)
            bytes = out.toByteArray()
            quality -= 10
        } while (bytes.size > TARGET_BYTES && quality >= 50)

        File(ctx.cacheDir, "up_${System.nanoTime()}.${if (webp) "webp" else "jpg"}").also { it.writeBytes(bytes) }
    }

    /** Media3 Transformer: 720p @ 2.5 Mbps H.264, clipped to 15 s. Must run on a Looper thread. */
    @OptIn(UnstableApi::class)
    suspend fun compressVideo(ctx: Context, uri: Uri): File = withContext(Dispatchers.Main) {
        val out = File(ctx.cacheDir, "up_${System.nanoTime()}.mp4")
        suspendCancellableCoroutine { cont ->
            val encoders = DefaultEncoderFactory.Builder(ctx)
                .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(VIDEO_BITRATE).build())
                .setEnableFallback(true)
                .build()
            val transformer = Transformer.Builder(ctx)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setEncoderFactory(encoders)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (cont.isActive) cont.resume(out)
                    }
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        if (cont.isActive) cont.resumeWithException(exportException)
                    }
                })
                .build()
            val item = EditedMediaItem.Builder(
                MediaItem.Builder().setUri(uri)
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder().setEndPositionMs(MAX_VIDEO_MS).build()
                    ).build()
            ).setEffects(Effects(emptyList(), listOf(Presentation.createForHeight(720)))).build()
            transformer.start(item, out.absolutePath)
            cont.invokeOnCancellation { transformer.cancel() }
        }
    }
}
