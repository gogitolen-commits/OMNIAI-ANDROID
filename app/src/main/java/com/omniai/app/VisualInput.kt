package com.omniai.app

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException

internal fun imagePicker() = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")

internal fun Activity.takeChatPhoto(request: Int): File {
    val folder = File(cacheDir, "camera").apply { mkdirs() }
    val file = File.createTempFile("photo-", ".jpg", folder)
    try {
        val uri = FileProvider.getUriForFile(this, "$packageName.camera", file)
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
            putExtra(MediaStore.EXTRA_OUTPUT, uri)
            clipData = ClipData.newRawUri("Photo OMNIAI", uri)
            addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        startActivityForResult(intent, request)
        return file
    } catch (failure: RuntimeException) {
        file.delete()
        throw failure
    }
}

internal fun prepareVisionImage(context: Context, uri: Uri): File {
    require(uri.scheme == "content")
    val resolver = context.contentResolver
    val image = if (Build.VERSION.SDK_INT >= 28) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
            val width = info.size.width
            val height = info.size.height
            require(width > 0 && height > 0 && width.toLong() * height <= 100_000_000)
            val (w, h) = visionDimensions(width, height)
            decoder.setTargetSize(w, h)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0 && bounds.outWidth.toLong() * bounds.outHeight <= 100_000_000)
        val size = maxOf(bounds.outWidth, bounds.outHeight)
        val options = BitmapFactory.Options().apply {
            inSampleSize = Integer.highestOneBit(maxOf(1, size / VISION_EDGE))
        }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: throw IOException("Image illisible.")
    }
    return try { storeVisionImage(context, image) } finally { image.recycle() }
}

internal fun storeVisionImage(context: Context, image: Bitmap): File {
    val (width, height) = visionDimensions(image.width, image.height)
    val reduced = if (width == image.width && height == image.height) image
        else Bitmap.createScaledBitmap(image, width, height, true)
    val folder = File(context.cacheDir, "vision").apply { mkdirs() }
    val file = File.createTempFile("image-", ".jpg", folder)
    try {
        file.outputStream().use { check(reduced.compress(Bitmap.CompressFormat.JPEG, 88, it)) }
        return file
    } catch (failure: Exception) {
        file.delete()
        throw failure
    } finally {
        if (reduced !== image) reduced.recycle()
    }
}

internal fun visionDimensions(width: Int, height: Int): Pair<Int, Int> {
    val edge = maxOf(width, height)
    return if (edge <= VISION_EDGE) width to height
    else (width.toLong() * VISION_EDGE / edge).toInt().coerceAtLeast(1) to
        (height.toLong() * VISION_EDGE / edge).toInt().coerceAtLeast(1)
}

private const val VISION_EDGE = 768
