package com.thenicebott.tiktokstickers

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.recyclerview.widget.RecyclerView
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class StickerThumbAdapter(
    private val urls: MutableList<String> = mutableListOf(),
    private val onSelectionChanged: (Int) -> Unit = {}
) : RecyclerView.Adapter<StickerThumbAdapter.ThumbViewHolder>() {

    val selectedUrls = mutableSetOf<String>()
    @Volatile private var closed = false
    private val imageCache = object : LruCache<String, Bitmap>(4 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }
    private val imageLoader = ThreadPoolExecutor(
        2,
        2,
        0L,
        TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(48),
        ImageThreadFactory(),
        ThreadPoolExecutor.AbortPolicy()
    )

    class ThumbViewHolder(val container: View) : RecyclerView.ViewHolder(container) {
        val imageView: ImageView = container.findViewById(R.id.thumbImage)
        val unselectedOverlay: View = container.findViewById(R.id.unselectedOverlay)
        val selectedBorder: View = container.findViewById(R.id.selectedBorder)
        val checkIcon: ImageView = container.findViewById(R.id.checkIcon)
        var boundUrl: String? = null
        var bindGeneration: Long = 0
        var imageTask: Future<*>? = null
    }

    fun submitList(newUrls: List<String>) {
        val previouslyKnown = urls.toSet()
        val previousSelection = selectedUrls.toSet()
        urls.clear()
        urls.addAll(newUrls.distinct())

        selectedUrls.clear()
        selectedUrls.addAll(previousSelection.intersect(urls.toSet()))
        selectedUrls.addAll(urls.filter { it !in previouslyKnown })
        notifyDataSetChanged()
        onSelectionChanged(selectedUrls.size)
    }

    fun clear() {
        urls.clear()
        selectedUrls.clear()
        notifyDataSetChanged()
        onSelectionChanged(0)
    }

    override fun onCreateViewHolder(parent: ViewGroup, position: Int): ThumbViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_sticker_thumb, parent, false)
        return ThumbViewHolder(view)
    }

    override fun onBindViewHolder(holder: ThumbViewHolder, position: Int) {
        val url = urls[position]
        holder.imageTask?.cancel(true)
        holder.imageTask = null
        holder.boundUrl = url
        val generation = ++holder.bindGeneration
        
        val isSelected = selectedUrls.contains(url)
        holder.container.isSelected = isSelected
        holder.container.contentDescription = "Sticker ${position + 1}, ${if (isSelected) "seleccionado" else "no seleccionado"}"
        holder.unselectedOverlay.visibility = if (isSelected) View.GONE else View.VISIBLE
        holder.selectedBorder.visibility = if (isSelected) View.VISIBLE else View.GONE
        holder.checkIcon.visibility = if (isSelected) View.VISIBLE else View.GONE

        holder.container.setOnClickListener {
            val currentPosition = holder.bindingAdapterPosition
            val currentUrl = urls.getOrNull(currentPosition)
            if (currentPosition == RecyclerView.NO_POSITION || currentUrl == null) return@setOnClickListener
            if (selectedUrls.contains(currentUrl)) {
                selectedUrls.remove(currentUrl)
            } else {
                selectedUrls.add(currentUrl)
            }
            notifyItemChanged(currentPosition)
            onSelectionChanged(selectedUrls.size)
        }

        val cached = synchronized(imageCache) { imageCache.get(url) }
        if (cached != null && !cached.isRecycled) {
            holder.imageView.setImageBitmap(cached)
        } else {
            holder.imageView.setImageDrawable(null)
            try {
                holder.imageTask = imageLoader.submit {
                    val bitmap = loadThumbnail(url) ?: return@submit
                    if (closed || Thread.currentThread().isInterrupted) return@submit
                    synchronized(imageCache) { imageCache.put(url, bitmap) }
                    holder.imageView.post {
                        if (!closed && holder.boundUrl == url && holder.bindGeneration == generation && !bitmap.isRecycled) {
                            holder.imageView.setImageBitmap(bitmap)
                        }
                    }
                }
            } catch (_: RejectedExecutionException) {
                // Keep the neutral placeholder if the bounded queue is saturated.
            }
        }
    }

    override fun onViewRecycled(holder: ThumbViewHolder) {
        holder.bindGeneration++
        holder.boundUrl = null
        holder.imageTask?.cancel(true)
        holder.imageTask = null
        holder.imageView.setImageDrawable(null)
        holder.container.setOnClickListener(null)
        super.onViewRecycled(holder)
    }

    /** Stop queued/running requests and release cached thumbnail memory with the owning screen. */
    fun close() {
        if (closed) return
        closed = true
        imageLoader.shutdownNow()
        synchronized(imageCache) { imageCache.evictAll() }
    }

    private fun loadThumbnail(source: String): Bitmap? {
        val sourceValidation = TikTokStickerUrlPolicy.validate(source)
        require(sourceValidation.allowed) {
            "Thumbnail source rejected (${sourceValidation.reason?.id ?: "unknown"})."
        }
        val parsed = URL(source)
        val connection = parsed.openConnection() as? HttpURLConnection ?: return null
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.instanceFollowRedirects = true
        // Keep the CDN request profile aligned with the WebView that produced the signed URL.
        connection.setRequestProperty("User-Agent", DESKTOP_USER_AGENT)
        try {
            connection.connect()
            require(connection.responseCode in 200..299) { "Thumbnail request failed" }
            require(connection.contentLengthLong <= 0L || connection.contentLengthLong <= MAX_IMAGE_BYTES) {
                "Thumbnail is too large"
            }
            val finalValidation = TikTokStickerUrlPolicy.validate(connection.url.toExternalForm())
            require(finalValidation.allowed) {
                "Thumbnail redirect rejected (${finalValidation.reason?.id ?: "unknown"})."
            }
            val bytes = connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    if (Thread.currentThread().isInterrupted || closed) return null
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_IMAGE_BYTES) { "Thumbnail is too large" }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            require(bounds.outWidth in 1..MAX_IMAGE_DIMENSION && bounds.outHeight in 1..MAX_IMAGE_DIMENSION) {
                "Thumbnail dimensions are not allowed"
            }
            require(bounds.outWidth.toLong() * bounds.outHeight <= MAX_IMAGE_PIXELS) { "Thumbnail has too many pixels" }
            val options = BitmapFactory.Options().apply {
                inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight)
            }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        } finally {
            connection.disconnect()
        }
    }

    private fun calculateInSampleSize(width: Int, height: Int): Int {
        var sample = 1
        while (maxOf(width / sample, height / sample) > TARGET_THUMBNAIL_PIXELS) sample *= 2
        return sample
    }

    private class ImageThreadFactory : ThreadFactory {
        private val nextId = AtomicInteger(1)
        override fun newThread(runnable: Runnable): Thread = Thread(runnable, "sticker-thumb-${nextId.getAndIncrement()}").apply {
            priority = Thread.NORM_PRIORITY - 1
            isDaemon = true
        }
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 15_000
        private const val MAX_IMAGE_BYTES = 5 * 1024 * 1024
        private const val MAX_IMAGE_DIMENSION = 4_096
        private const val MAX_IMAGE_PIXELS = 8_000_000L
        private const val TARGET_THUMBNAIL_PIXELS = 256
        private const val DESKTOP_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    }

    override fun getItemCount(): Int = urls.size
}
