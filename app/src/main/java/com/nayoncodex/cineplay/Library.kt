package com.nayoncodex.cineplay

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size

object Library {

    fun loadVideos(context: Context): List<VideoItem> {
        val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val projection = mutableListOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME
        )
        if (Build.VERSION.SDK_INT >= 29) projection.add(MediaStore.Video.Media.RELATIVE_PATH)
        val result = mutableListOf<VideoItem>()
        try {
            context.contentResolver.query(
                collection, projection.toTypedArray(), null, null,
                MediaStore.Video.Media.DATE_ADDED + " DESC"
            )?.use { c ->
                val idI = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameI = c.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val durI = c.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val sizeI = c.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val wI = c.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
                val hI = c.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)
                val dateI = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
                val bucketI = c.getColumnIndex(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                val relI = if (Build.VERSION.SDK_INT >= 29)
                    c.getColumnIndex(MediaStore.Video.Media.RELATIVE_PATH) else -1
                while (c.moveToNext()) {
                    val id = c.getLong(idI)
                    val uri = ContentUris.withAppendedId(collection, id)
                    val bucket = if (bucketI >= 0) c.getString(bucketI) else null
                    val rel = if (relI >= 0) c.getString(relI) else null
                    result.add(
                        VideoItem(
                            id = id,
                            uriString = uri.toString(),
                            title = c.getString(nameI) ?: "Video",
                            folder = bucket?.takeIf { it.isNotBlank() }
                                ?: Logic.folderName(rel, "Internal storage"),
                            durationMs = c.getLong(durI),
                            size = c.getLong(sizeI),
                            width = c.getInt(wI),
                            height = c.getInt(hI),
                            dateAdded = c.getLong(dateI)
                        )
                    )
                }
            }
        } catch (e: Exception) {
            // Permission or provider issue: caller shows honest empty/denied state.
        }
        return result
    }

    fun thumbnail(context: Context, uriString: String): Bitmap? {
        return try {
            val uri = Uri.parse(uriString)
            if (Build.VERSION.SDK_INT >= 29) {
                context.contentResolver.loadThumbnail(uri, Size(320, 200), null)
            } else {
                @Suppress("DEPRECATION")
                MediaStore.Video.Thumbnails.getThumbnail(
                    context.contentResolver,
                    ContentUris.parseId(uri),
                    MediaStore.Video.Thumbnails.MINI_KIND, null
                )
            }
        } catch (e: Exception) {
            null
        }
    }
}
