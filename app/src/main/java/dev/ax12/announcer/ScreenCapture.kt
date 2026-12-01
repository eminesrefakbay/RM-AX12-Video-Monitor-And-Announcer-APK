// AX-HUD: video monitor, HUD and voice announcer for the RadioMaster AX12.
// Copyright (C) 2026 eminesrefakbay
// SPDX-License-Identifier: GPL-3.0-or-later
// With the additional permission for the RadioMaster AX SDK described in the LICENSE file.

package dev.ax12.announcer

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ScreenCapture {
    /**
     * [video]: the SurfaceView of the video lab path, when it is the one showing the video. A copy of the window does not hold a
     * SurfaceView's picture (the window has a transparent hole there), so the picture is copied on its own and put under the window.
     */
    fun captureAndSave(activity: Activity, onSaved: () -> Unit, onFailure: () -> Unit, video: SurfaceView? = null) {
        val decor = activity.window.decorView
        val width = decor.width
        val height = decor.height
        if (width <= 0 || height <= 0) {
            onFailure()
            return
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PixelCopy.request(
                activity.window,
                bitmap,
                PixelCopy.OnPixelCopyFinishedListener { result ->
                    if (result == PixelCopy.SUCCESS) withVideo(activity, bitmap, video, onSaved, onFailure)
                    else {
                        bitmap.recycle()
                        onFailure()
                    }
                },
                Handler(Looper.getMainLooper())
            )
        } else {
            decor.draw(Canvas(bitmap))
            saveAsync(activity.applicationContext, bitmap, onSaved, onFailure)
        }
    }

    /** Put the SurfaceView's picture under the window copy, then save. If the picture cannot be copied, the window alone is saved. */
    private fun withVideo(activity: Activity, window: Bitmap, video: SurfaceView?, onSaved: () -> Unit, onFailure: () -> Unit) {
        val context = activity.applicationContext
        if (video == null || video.visibility != View.VISIBLE || !video.holder.surface.isValid || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            saveAsync(context, window, onSaved, onFailure)
            return
        }
        val frame = video.holder.surfaceFrame
        if (frame.width() <= 0 || frame.height() <= 0) {
            saveAsync(context, window, onSaved, onFailure)
            return
        }
        val picture = Bitmap.createBitmap(frame.width(), frame.height(), Bitmap.Config.ARGB_8888)
        try {
            PixelCopy.request(video, picture, PixelCopy.OnPixelCopyFinishedListener { result ->
                if (result != PixelCopy.SUCCESS) {
                    Diagnostics.event("screenshot", "the video picture could not be copied (code $result); saved without it", "warn")
                    picture.recycle()
                    saveAsync(context, window, onSaved, onFailure)
                    return@OnPixelCopyFinishedListener
                }
                val out = Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                canvas.drawColor(Color.BLACK)
                // The view is sized, centred and turned in place (CameraPreview.applySurfaceLayout): do the same to the picture.
                val parent = video.parent as? View
                val ox = if (parent != null) IntArray(2).also { parent.getLocationInWindow(it) }[0].toFloat() else 0f
                val oy = if (parent != null) IntArray(2).also { parent.getLocationInWindow(it) }[1].toFloat() else 0f
                val cx = ox + video.left + video.width / 2f
                val cy = oy + video.top + video.height / 2f
                val m = Matrix()
                m.postScale(video.width.toFloat() / picture.width, video.height.toFloat() / picture.height)
                m.postTranslate(cx - video.width / 2f, cy - video.height / 2f)
                m.postRotate(video.rotation, cx, cy)
                canvas.drawBitmap(picture, m, Paint(Paint.FILTER_BITMAP_FLAG))
                canvas.drawBitmap(window, 0f, 0f, null)
                picture.recycle()
                window.recycle()
                saveAsync(context, out, onSaved, onFailure)
            }, Handler(Looper.getMainLooper()))
        } catch (e: Exception) {
            Diagnostics.event("screenshot", "the video picture could not be copied: " + e.javaClass.simpleName, "warn")
            picture.recycle()
            saveAsync(context, window, onSaved, onFailure)
        }
    }

    private fun saveAsync(context: Context, bitmap: Bitmap, onSaved: () -> Unit, onFailure: () -> Unit) {
        Thread({
            try {
                save(context, bitmap)
                Handler(Looper.getMainLooper()).post(onSaved)
            } catch (e: Exception) {
                Diagnostics.event("screenshot", "could not save a screenshot: " + e.javaClass.simpleName + ": " + (e.message ?: ""), "warn")
                Handler(Looper.getMainLooper()).post(onFailure)
            } finally {
                bitmap.recycle()
            }
        }, "screenshot-save").start()
    }

    @Throws(IOException::class)
    private fun save(context: Context, bitmap: Bitmap) {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date())
        val fileName = "AX-HUD-$stamp.png"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveToMediaStore(context, bitmap, fileName)
        } else {
            saveToPictures(context, bitmap, fileName)
        }
    }

    @Throws(IOException::class)
    private fun saveToMediaStore(context: Context, bitmap: Bitmap, fileName: String) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/AX-HUD")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Could not create screenshot in MediaStore")
        try {
            val stream = resolver.openOutputStream(uri) ?: throw IOException("Could not open screenshot output")
            stream.use {
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException("Could not encode screenshot")
            }
            val ready = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            if (resolver.update(uri, ready, null, null) <= 0) throw IOException("Could not finish saving screenshot")
        } catch (e: IOException) {
            resolver.delete(uri, null, null)
            throw e
        } catch (e: SecurityException) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    @Throws(IOException::class)
    private fun saveToPictures(context: Context, bitmap: Bitmap, fileName: String) {
        if (Environment.getExternalStorageState() != Environment.MEDIA_MOUNTED) throw IOException("The storage is not available")
        val directory = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "AX-HUD")
        // isDirectory, not exists: without the read permission a folder that is there can look missing, and mkdirs then reports a failure
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) throw IOException("Could not create screenshot folder")
        val file = File(directory, fileName)
        FileOutputStream(file).use {
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException("Could not encode screenshot")
        }
        MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf("image/png"), null)
    }
}
