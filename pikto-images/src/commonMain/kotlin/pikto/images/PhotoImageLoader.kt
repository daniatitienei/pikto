package pikto.images

import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Decodes assets out of the photo library into Compose [ImageBitmap]s, through a memory cache and
 * (for thumbnails) a disk cache that survives launches.
 *
 * One instance is meant to serve the whole app: the caches, the in-flight decode registry and the
 * bounded decode pool all live inside it, so a second instance is a second set of everything and
 * the two will fight over the same disk directory. Build one, keep it, and hand it to Compose with
 * [ProvidePhotoImageLoader] or your dependency graph.
 *
 * Nothing here throws. An asset that has been deleted, a decode the platform refuses and a
 * corrupt cache entry all come back as `null`, because every one of them means the same thing to a
 * caller with a hole in its layout to fill.
 */
public interface PhotoImageLoader {

    /**
     * The already-decoded bitmap, or `null` if it is not in memory.
     *
     * Never suspends and never starts work, so a composable can paint a warm image on its very
     * first frame rather than showing a placeholder for one frame while a coroutine starts.
     */
    public fun peek(assetId: String, size: ImageSize): ImageBitmap?

    /**
     * The bitmap, decoding it if needed. Memory, then disk, then the platform.
     *
     * Callers asking for the same asset at the same size share one decode, and a caller that
     * cancels does not cancel the decode for everyone else. The result still lands in the cache
     * for whoever is about to need it.
     */
    public suspend fun load(assetId: String, size: ImageSize): ImageBitmap?

    /**
     * Starts decoding [assetIds] in the given order without waiting for any of them, so they are
     * warm by the time something asks. Ids that are already cached or already in flight cost
     * nothing, which makes re-issuing an overlapping window on every scroll cheap.
     */
    public fun prefetch(assetIds: List<String>, size: ImageSize)

    /**
     * iCloud downloads in flight, as asset id to progress from 0 to 1. An asset is in here only
     * while its original is being fetched from iCloud to decode it, and drops out as soon as the
     * decode has what it needs, whether that succeeded or not.
     *
     * Always empty on Android, where MediaStore only lists files that are already on the device.
     * Read it through [rememberDownloadProgress] in a composable.
     */
    public val downloadProgress: StateFlow<Map<String, Float>>
        get() = NoDownloads

    /**
     * The depth map of a photo with [pikto.PhotoSubtype.DEPTH], as a greyscale image where near is
     * bright and far is dark, or `null` if the photo carries none this loader can read.
     *
     * Usually smaller than the photo (a few hundred pixels a side) and in the same orientation, so
     * draw it scaled to the photo's box. Kept in the full image memory cache once loaded.
     *
     * - **iOS:** the disparity data any Portrait or depth-capturing camera writes.
     * - **Android:** JPEGs in Dynamic Depth 1.0, which Pixel and most Android cameras write for
     *   Portrait shots, or in Google's older 2014 depth format. Manufacturers that keep depth in a
     *   private format of their own, Samsung among them, come back `null`.
     */
    public suspend fun loadDepthMap(assetId: String): ImageBitmap? = null
}

private val NoDownloads: StateFlow<Map<String, Float>> = MutableStateFlow(emptyMap())

/**
 * Budgets and limits for a [PhotoImageLoader].
 *
 * Thumbnails and full images get separate memory budgets on purpose. Sharing one is a trap: a
 * handful of full-screen decodes, a dozen megabytes each on a dense display, evict every thumbnail
 * in the cache, so coming back from a viewer to a grid re-decodes the entire grid.
 *
 * @property thumbnailMemoryBytes Memory budget for [ImageSize.Thumbnail] decodes.
 * @property fullImageMemoryBytes Memory budget for [ImageSize.Full] decodes.
 * @property diskCacheBytes Ceiling for the on-disk thumbnail cache. Trimmed least-recently-used,
 *   once per process, off the launch path. Ignored when [diskCache] is set.
 * @property maxParallelFullDecodes Bounded low, because a full-screen decode is expensive and two
 *   of them already saturate the IO path.
 * @property maxParallelThumbnailDecodes Thumbnails are cheap and arrive in rows, so a slightly
 *   wider window pays off.
 * @property diskCache Somewhere other than the platform cache directory to keep encoded
 *   thumbnails, or `null` for the default. Pass [PhotoDiskCache.None] to keep nothing on disk.
 *
 * Most apps never need the byte counts: pick a [CacheSize] instead.
 *
 * ```kotlin
 * ImageLoaderConfig(CacheSize.LARGE)
 * ```
 *
 * Set the bytes directly only when a preset does not fit:
 *
 * ```kotlin
 * ImageLoaderConfig(
 *     thumbnailMemoryBytes = 32L * 1024 * 1024,
 *     fullImageMemoryBytes = 128L * 1024 * 1024,
 *     diskCacheBytes = 80L * 1024 * 1024,
 * )
 * ```
 */
public data class ImageLoaderConfig(
    val thumbnailMemoryBytes: Long = CacheSize.MEDIUM.thumbnailMemoryBytes,
    val fullImageMemoryBytes: Long = CacheSize.MEDIUM.fullImageMemoryBytes,
    val diskCacheBytes: Long = CacheSize.MEDIUM.diskCacheBytes,
    val maxParallelFullDecodes: Int = 2,
    val maxParallelThumbnailDecodes: Int = 3,
    val diskCache: PhotoDiskCache? = null,
) {
    /** All three cache budgets from one [CacheSize] preset. */
    public constructor(
        cacheSize: CacheSize,
        maxParallelFullDecodes: Int = 2,
        maxParallelThumbnailDecodes: Int = 3,
        diskCache: PhotoDiskCache? = null,
    ) : this(
        thumbnailMemoryBytes = cacheSize.thumbnailMemoryBytes,
        fullImageMemoryBytes = cacheSize.fullImageMemoryBytes,
        diskCacheBytes = cacheSize.diskCacheBytes,
        maxParallelFullDecodes = maxParallelFullDecodes,
        maxParallelThumbnailDecodes = maxParallelThumbnailDecodes,
        diskCache = diskCache,
    )

    init {
        require(thumbnailMemoryBytes > 0) { "thumbnailMemoryBytes must be positive" }
        require(fullImageMemoryBytes > 0) { "fullImageMemoryBytes must be positive" }
        require(diskCacheBytes >= 0) { "diskCacheBytes cannot be negative" }
        require(maxParallelFullDecodes > 0) { "maxParallelFullDecodes must be positive" }
        require(maxParallelThumbnailDecodes > 0) { "maxParallelThumbnailDecodes must be positive" }
    }
}

/**
 * Ready-made cache budgets for [ImageLoaderConfig], scaled together so the memory and disk caches
 * stay in proportion to each other.
 */
public enum class CacheSize(
    internal val thumbnailMemoryBytes: Long,
    internal val fullImageMemoryBytes: Long,
    internal val diskCacheBytes: Long,
) {
    /** Half of [MEDIUM]: 12 MB of thumbnails, 48 MB of full images, 20 MB on disk. */
    SMALL(thumbnailMemoryBytes = 12 * MB, fullImageMemoryBytes = 48 * MB, diskCacheBytes = 20 * MB),

    /** The default: 24 MB of thumbnails, 96 MB of full images, 40 MB on disk. */
    MEDIUM(thumbnailMemoryBytes = 24 * MB, fullImageMemoryBytes = 96 * MB, diskCacheBytes = 40 * MB),

    /** Twice [MEDIUM], for galleries that scroll far and come back often. */
    LARGE(thumbnailMemoryBytes = 48 * MB, fullImageMemoryBytes = 192 * MB, diskCacheBytes = 80 * MB),
}

private const val MB: Long = 1024L * 1024

/**
 * Creates a [PhotoImageLoader] for the current platform.
 *
 * On Android this uses the application context captured by Pikto's app-startup initializer, so it
 * can be called from anywhere. Use the `PhotoImageLoader(context, config)` overload in
 * `androidMain` if you removed that initializer.
 */
public expect fun PhotoImageLoader(
    config: ImageLoaderConfig = ImageLoaderConfig(),
): PhotoImageLoader
