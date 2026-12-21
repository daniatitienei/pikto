package pikto.images

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ImageLoaderConfigTest {

    @Test
    fun `the default config is the medium preset`() {
        assertEquals(ImageLoaderConfig(), ImageLoaderConfig(CacheSize.MEDIUM))
    }

    @Test
    fun `presets grow every budget together`() {
        val small = ImageLoaderConfig(CacheSize.SMALL)
        val medium = ImageLoaderConfig(CacheSize.MEDIUM)
        val large = ImageLoaderConfig(CacheSize.LARGE)

        assertTrue(small.thumbnailMemoryBytes < medium.thumbnailMemoryBytes)
        assertTrue(medium.thumbnailMemoryBytes < large.thumbnailMemoryBytes)
        assertTrue(small.fullImageMemoryBytes < medium.fullImageMemoryBytes)
        assertTrue(medium.fullImageMemoryBytes < large.fullImageMemoryBytes)
        assertTrue(small.diskCacheBytes < medium.diskCacheBytes)
        assertTrue(medium.diskCacheBytes < large.diskCacheBytes)
    }

    @Test
    fun `a preset keeps the other settings it is given`() {
        val config = ImageLoaderConfig(CacheSize.LARGE, maxParallelFullDecodes = 1, diskCache = PhotoDiskCache.None)

        assertEquals(1, config.maxParallelFullDecodes)
        assertEquals(PhotoDiskCache.None, config.diskCache)
        assertEquals(ImageLoaderConfig(CacheSize.LARGE).diskCacheBytes, config.diskCacheBytes)
    }

    @Test
    fun `byte counts can still be set directly`() {
        val config = ImageLoaderConfig(thumbnailMemoryBytes = 32L * 1024 * 1024, diskCache = PhotoDiskCache.None)

        assertEquals(32L * 1024 * 1024, config.thumbnailMemoryBytes)
        assertEquals(ImageLoaderConfig().fullImageMemoryBytes, config.fullImageMemoryBytes)
    }
}
