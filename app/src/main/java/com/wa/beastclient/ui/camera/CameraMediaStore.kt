package com.wa.beastclient.ui.camera

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** A photo or video handed back by the camera (or picked from the recent strip). */
data class CapturedMedia(val uri: Uri, val mimeType: String) {
    val isVideo: Boolean get() = mimeType.startsWith("video/", ignoreCase = true)
}

/** Where the camera writes its files: app cache, shared through the existing FileProvider. */
internal object CameraCaptureFiles {
    private const val DIR = "camera_captures"

    fun dir(context: Context): File = File(context.cacheDir, DIR).apply { mkdirs() }

    fun newPhotoFile(context: Context): File = File(dir(context), "wupp_cam_${System.currentTimeMillis()}.jpg")

    fun newVideoFile(context: Context): File = File(dir(context), "wupp_cam_${System.currentTimeMillis()}.mp4")

    fun uriFor(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    /** Sent media is copied first, so day-old camera files are leftovers. */
    suspend fun deleteStaleCaptures(context: Context) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        runCatching {
            dir(context).listFiles()?.forEach { file ->
                if (file.isFile && CameraUiLogic.isStaleCapture(file.lastModified(), now)) file.delete()
            }
        }
    }
}

/** One item in the recent photos strip. */
internal data class RecentMediaItem(
    val id: Long,
    val uri: Uri,
    val mimeType: String,
    val isVideo: Boolean,
    val durationMs: Long
)

/** Reads the newest photos and videos on the phone for the strip above the shutter. */
internal object RecentMediaStore {
    private val thumbCache = object : LruCache<Long, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: Long, value: Bitmap): Int = value.byteCount
    }

    /** Permissions that let us read recent photos (any one of them is enough). */
    fun readPermissions(includeVideo: Boolean): Array<String> = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> buildList {
            add(Manifest.permission.READ_MEDIA_IMAGES)
            if (includeVideo) add(Manifest.permission.READ_MEDIA_VIDEO)
        }.toTypedArray()
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    fun hasReadAccess(context: Context, includeVideo: Boolean): Boolean {
        val granted = { perm: String ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        ) {
            return true
        }
        return readPermissions(includeVideo).any(granted)
    }

    suspend fun loadRecent(context: Context, includeVideo: Boolean, limit: Int = 40): List<RecentMediaItem> =
        withContext(Dispatchers.IO) {
            runCatching { query(context.contentResolver, includeVideo, limit) }.getOrDefault(emptyList())
        }

    private fun query(resolver: ContentResolver, includeVideo: Boolean, limit: Int): List<RecentMediaItem> {
        val filesUri = MediaStore.Files.getContentUri("external")
        val hasDurationColumn = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val projection = buildList {
            add(MediaStore.Files.FileColumns._ID)
            add(MediaStore.Files.FileColumns.MEDIA_TYPE)
            add(MediaStore.Files.FileColumns.MIME_TYPE)
            if (hasDurationColumn) add(MediaStore.Files.FileColumns.DURATION)
        }.toTypedArray()
        val types = buildList {
            add(MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE)
            if (includeVideo) add(MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO)
        }
        val selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (${types.joinToString(",") { "?" }})" +
            " AND ${MediaStore.Files.FileColumns.SIZE} > 0"
        val args = types.map { it.toString() }.toTypedArray()
        val queryArgs = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
            putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.Files.FileColumns.DATE_ADDED))
            putInt(ContentResolver.QUERY_ARG_SORT_DIRECTION, ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
            putInt(ContentResolver.QUERY_ARG_LIMIT, limit)
        }
        val out = mutableListOf<RecentMediaItem>()
        resolver.query(filesUri, projection, queryArgs, null)?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val typeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
            val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
            val durationCol = if (hasDurationColumn) cursor.getColumnIndex(MediaStore.Files.FileColumns.DURATION) else -1
            while (cursor.moveToNext() && out.size < limit) {
                val id = cursor.getLong(idCol)
                val isVideo = cursor.getInt(typeCol) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                val base = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val mime = cursor.getString(mimeCol)?.takeIf { it.isNotBlank() } ?: if (isVideo) "video/mp4" else "image/jpeg"
                val duration = if (durationCol >= 0 && !cursor.isNull(durationCol)) cursor.getLong(durationCol) else 0L
                out += RecentMediaItem(id, ContentUris.withAppendedId(base, id), mime, isVideo, duration)
            }
        }
        return out
    }

    /** Small square thumbnail, cached in memory while the app runs. */
    @Suppress("DEPRECATION")
    suspend fun thumbnail(context: Context, item: RecentMediaItem, sizePx: Int): Bitmap? {
        thumbCache.get(item.id)?.let { return it }
        val bitmap = withContext(Dispatchers.IO) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    context.contentResolver.loadThumbnail(item.uri, Size(sizePx, sizePx), null)
                } else if (item.isVideo) {
                    MediaStore.Video.Thumbnails.getThumbnail(
                        context.contentResolver, item.id, MediaStore.Video.Thumbnails.MINI_KIND, null
                    )
                } else {
                    MediaStore.Images.Thumbnails.getThumbnail(
                        context.contentResolver, item.id, MediaStore.Images.Thumbnails.MINI_KIND, null
                    )
                }
            }.getOrNull()
        }
        if (bitmap != null) thumbCache.put(item.id, bitmap)
        return bitmap
    }
}
