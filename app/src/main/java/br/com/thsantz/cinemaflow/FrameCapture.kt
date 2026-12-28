package br.com.thsantz.cinemaflow

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.media3.ui.PlayerView
import java.io.File
import java.io.FileInputStream

internal fun capturePlayerViewFrame(
    context: Context,
    playerView: PlayerView?,
    onComplete: (Boolean) -> Unit
) = captureVideoViewFrame(context, playerView, onComplete)

internal fun captureVideoViewFrame(
    context: Context,
    videoContainer: View?,
    onComplete: (Boolean) -> Unit
) {
    if (videoContainer == null) {
        onComplete(false)
        return
    }
    val surfaceView = findVideoSurface(videoContainer)
    val textureView = findTextureView(videoContainer)
    if (surfaceView != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
        surfaceView.holder.surface?.isValid == true
    ) {
        val bitmap = Bitmap.createBitmap(
            surfaceView.width.coerceAtLeast(1),
            surfaceView.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888
        )
        PixelCopy.request(surfaceView, bitmap, { result ->
            if (result == PixelCopy.SUCCESS) {
                saveBitmapAsync(context, bitmap, onComplete)
            } else {
                bitmap.recycle()
                onComplete(false)
            }
        }, Handler(Looper.getMainLooper()))
        return
    }
    val bitmap = textureView?.bitmap
    if (bitmap != null) {
        saveBitmapAsync(context, bitmap, onComplete)
    } else {
        onComplete(false)
    }
}

private fun findVideoSurface(view: View): SurfaceView? {
    if (view is SurfaceView) return view
    if (view is ViewGroup) {
        for (index in 0 until view.childCount) {
            findVideoSurface(view.getChildAt(index))?.let { return it }
        }
    }
    return null
}

private fun findTextureView(view: View): TextureView? {
    if (view is TextureView) return view
    if (view is ViewGroup) {
        for (index in 0 until view.childCount) {
            findTextureView(view.getChildAt(index))?.let { return it }
        }
    }
    return null
}

internal fun saveFrameFileAsync(context: Context, file: File, onComplete: (Boolean) -> Unit) {
    Thread {
        val success = runCatching {
            var attempts = 0
            while ((!file.exists() || file.length() <= 0L) && attempts < 20) {
                Thread.sleep(100)
                attempts++
            }
            if (!file.exists() || file.length() <= 0L) return@runCatching false
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "CinemaFlow_${System.currentTimeMillis()}.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/CinemaFlow")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            val destination = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@runCatching false
            try {
                resolver.openOutputStream(destination, "w")?.use { output ->
                    FileInputStream(file).use { input -> input.copyTo(output) }
                } ?: throw IllegalStateException("Não foi possível abrir o destino da captura")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val ready = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                    resolver.update(destination, ready, null, null)
                }
                true
            } catch (error: Throwable) {
                resolver.delete(destination, null, null)
                throw error
            }
        }.getOrDefault(false)
        Handler(Looper.getMainLooper()).post { onComplete(success) }
    }.start()
}

private fun saveBitmapAsync(context: Context, bitmap: Bitmap, onComplete: (Boolean) -> Unit) {
    Thread {
        val success = runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "CinemaFlow_${System.currentTimeMillis()}.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/CinemaFlow")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            val destination: Uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@runCatching false
            try {
                resolver.openOutputStream(destination, "w")?.use { output ->
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                        throw IllegalStateException("Falha ao codificar a imagem")
                    }
                } ?: throw IllegalStateException("Não foi possível abrir o destino da captura")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val ready = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                    resolver.update(destination, ready, null, null)
                }
                true
            } catch (error: Throwable) {
                resolver.delete(destination, null, null)
                throw error
            }
        }.getOrDefault(false)
        bitmap.recycle()
        Handler(Looper.getMainLooper()).post { onComplete(success) }
    }.start()
}
