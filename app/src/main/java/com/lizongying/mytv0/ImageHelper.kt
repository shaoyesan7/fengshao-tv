package com.lizongying.mytv0

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.util.Log
import com.bumptech.glide.Glide
import com.lizongying.mytv0.requests.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap


class ImageHelper(private val context: Context) {
    private val cacheDir = context.cacheDir

    fun cacheRoot(): File = cacheDir

    private var dir: File = File(cacheDir, LOGO)
    private val files = ConcurrentHashMap<String, File>()

    init {
        if (!dir.exists()) {
            dir.mkdir()
        }
        dir.listFiles()?.forEach { file ->
            files[file.name] = file
        }
    }

    private suspend fun downloadImage(url: String, file: File): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                val request = okhttp3.Request.Builder()
                    .url(url)
                    .build()

                HttpClient.okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext false
                    val body = response.bodyAlias() ?: return@withContext false
                    // Hard per-logo cap: a huge "logo" must not eat the budget.
                    if (body.contentLength() > Subscriptions.LOGO_MAX_BYTES) {
                        return@withContext false
                    }
                    file.parentFile?.mkdirs()
                    body.byteStream().copyTo(file.outputStream())
                    if (file.length() > Subscriptions.LOGO_MAX_BYTES) {
                        file.delete()
                        return@withContext false
                    }
                    true
                }
            } catch (e: Exception) {
//                Log.e(TAG, "downloadImage error $url", e)
                Log.e(TAG, "downloadImage error $url")
                false
            }
        }
    }

    suspend fun preloadImage(
        key: String,
        urlList: List<String>,
        evict: Boolean = true,
    ) {
        val file = files[key]
        if (file != null) {
            file.setLastModified(System.currentTimeMillis())
            return
        }
        if (files.size >= Subscriptions.LOGO_MAX_COUNT) return

        if (urlList.isEmpty()) {
            return
        }

        for (url in urlList) {
            val file = File(cacheDir, "$LOGO/$key")
            if (downloadImage(url, file)) {
                files[file.name] = file
                if (evict) evictOverBudget()
                break
            }
        }
    }

    fun loadImage(
        key: String,
        imageView: androidx.appcompat.widget.AppCompatImageView,
        bitmap: Bitmap,
        url: String,
    ) {
        val file = files[key]
        if (file != null) {
            file.setLastModified(System.currentTimeMillis())
            Glide.with(context)
                .load(file)
                .fitCenter()
                .into(imageView)
            return
        }

        if (url.isEmpty()) {
            Log.i(TAG, "$key image bitmap")
            Glide.with(context)
                .load(bitmap)
                .fitCenter()
                .into(imageView)
        } else {
            Log.i(TAG, "$key image $url")
            Glide.with(context)
                .load(url)
                .placeholder(BitmapDrawable(context.resources, bitmap))
                .fitCenter()
                .into(imageView)
        }
    }

    fun clearImage() {
        val dir = File(cacheDir, LOGO)
        if (dir.exists()) {
            dir.deleteRecursively()
        }
        dir.mkdirs()
        files.clear()
    }

    /** LRU: keep logo cache within its byte/count budget, oldest first. */
    fun evictOverBudget() {
        val all = dir.listFiles()?.filter { it.isFile } ?: return
        val plan = Subscriptions.evictionPlan(
            all.map { Subscriptions.CacheFile(it.name, it.length(), it.lastModified()) },
            Subscriptions.LOGO_CAP, Subscriptions.LOGO_MAX_COUNT
        )
        for (name in plan) {
            File(dir, name).delete()
            files.remove(name)
        }
    }

    companion object {
        const val TAG = "ImageHelper"
        const val LOGO = "logo"
    }
}
