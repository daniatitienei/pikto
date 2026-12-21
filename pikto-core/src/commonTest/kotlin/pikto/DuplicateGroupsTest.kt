package pikto

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class DuplicateGroupsTest {

    private val t0 = Instant.parse("2026-07-25T12:00:00Z")

    private fun photo(
        id: String,
        createdAt: Instant = t0,
        sizeBytes: Long? = 1_000L,
        width: Int = 1080,
        height: Int = 1920,
        mediaType: MediaType = MediaType.IMAGE,
    ): PhotoAsset = PhotoAsset(
        id = id,
        createdAt = createdAt,
        width = width,
        height = height,
        mediaType = mediaType,
        sizeBytes = sizeBytes,
    )

    private fun List<DuplicateGroup>.ids(): List<List<String>> = map { group -> group.assets.map(PhotoAsset::id) }

    @Test
    fun `identical size and dimensions are grouped as exact`() {
        val groups = listOf(photo("a", sizeBytes = 5_000L), photo("b", sizeBytes = 5_000L)).findDuplicateGroups()

        assertEquals(listOf(listOf("a", "b")), groups.ids())
        assertEquals(DuplicateTier.EXACT, groups.single().tier)
    }

    @Test
    fun `different dimensions are never grouped`() {
        val groups = listOf(
            photo("a", sizeBytes = 5_000L, width = 1080, height = 1920),
            photo("b", sizeBytes = 5_000L, width = 1920, height = 1080),
        ).findDuplicateGroups()

        assertTrue(groups.isEmpty())
    }

    @Test
    fun `unknown or zero sizes are never grouped`() {
        val groups = listOf(
            photo("a", sizeBytes = null),
            photo("b", sizeBytes = null),
            photo("c", sizeBytes = 0L),
            photo("d", sizeBytes = 0L),
        ).findDuplicateGroups()

        assertTrue(groups.isEmpty())
    }

    @Test
    fun `assets without reported dimensions are never grouped`() {
        val groups = listOf(
            photo("a", width = 0, height = 0),
            photo("b", width = 0, height = 0),
        ).findDuplicateGroups()

        assertTrue(groups.isEmpty())
    }

    @Test
    fun `videos are never grouped`() {
        val groups = listOf(
            photo("a", sizeBytes = 5_000L, mediaType = MediaType.VIDEO),
            photo("b", sizeBytes = 5_000L, mediaType = MediaType.VIDEO),
        ).findDuplicateGroups()

        assertTrue(groups.isEmpty())
    }

    @Test
    fun `shots just inside the burst window with close sizes are grouped as similar`() {
        val groups = listOf(
            photo("a", createdAt = t0, sizeBytes = 5_000L),
            photo("b", createdAt = t0 + 5.seconds, sizeBytes = 5_100L),
        ).findDuplicateGroups()

        assertEquals(listOf(listOf("a", "b")), groups.ids())
        assertEquals(DuplicateTier.SIMILAR, groups.single().tier)
    }

    @Test
    fun `shots just outside the burst window are not grouped`() {
        val groups = listOf(
            photo("a", createdAt = t0, sizeBytes = 5_000L),
            photo("b", createdAt = t0 + 5_001.milliseconds, sizeBytes = 5_100L),
        ).findDuplicateGroups()

        assertTrue(groups.isEmpty())
    }

    @Test
    fun `shots outside the size tolerance are not grouped`() {
        val groups = listOf(
            photo("a", createdAt = t0, sizeBytes = 5_000L),
            photo("b", createdAt = t0 + 1.seconds, sizeBytes = 5_200L),
        ).findDuplicateGroups()

        assertTrue(groups.isEmpty())
    }

    @Test
    fun `a burst chains through each shot rather than matching the first`() {
        // c is 8s after a, outside the window, but each step is 4s, so all three are one burst.
        val groups = listOf(
            photo("a", createdAt = t0, sizeBytes = 5_000L),
            photo("b", createdAt = t0 + 4.seconds, sizeBytes = 5_050L),
            photo("c", createdAt = t0 + 8.seconds, sizeBytes = 5_100L),
        ).findDuplicateGroups()

        assertEquals(listOf(listOf("a", "b", "c")), groups.ids())
    }

    @Test
    fun `a gap splits a sweep into separate bursts`() {
        val groups = listOf(
            photo("a", createdAt = t0, sizeBytes = 5_000L),
            photo("b", createdAt = t0 + 1.seconds, sizeBytes = 5_010L),
            photo("c", createdAt = t0 + 1.hours, sizeBytes = 5_020L),
            photo("d", createdAt = t0 + 1.hours + 1.seconds, sizeBytes = 5_030L),
        ).findDuplicateGroups()

        assertEquals(listOf(listOf("c", "d"), listOf("a", "b")), groups.ids())
    }

    @Test
    fun `an asset never lands in two groups`() {
        // b matches a exactly and is also within the burst window and tolerance of c.
        val groups = listOf(
            photo("a", createdAt = t0, sizeBytes = 5_000L),
            photo("b", createdAt = t0 + 2.seconds, sizeBytes = 5_000L),
            photo("c", createdAt = t0 + 4.seconds, sizeBytes = 5_050L),
        ).findDuplicateGroups()

        val members = groups.flatMap { it.assets }.map(PhotoAsset::id)
        assertEquals(members.size, members.toSet().size)
        assertEquals(listOf(listOf("a", "b")), groups.filter { it.tier == DuplicateTier.EXACT }.ids())
    }

    @Test
    fun `members are oldest first and groups newest first`() {
        val groups = listOf(
            photo("older2", createdAt = t0 + 1.seconds, sizeBytes = 1_000L),
            photo("older1", createdAt = t0, sizeBytes = 1_000L),
            photo("newer2", createdAt = t0 + 1.hours + 1.seconds, sizeBytes = 2_000L),
            photo("newer1", createdAt = t0 + 1.hours, sizeBytes = 2_000L),
        ).findDuplicateGroups()

        assertEquals(listOf(listOf("newer1", "newer2"), listOf("older1", "older2")), groups.ids())
    }

    @Test
    fun `thresholds can be tightened`() {
        val shots = listOf(
            photo("a", createdAt = t0, sizeBytes = 5_000L),
            photo("b", createdAt = t0 + 2.seconds, sizeBytes = 5_100L),
        )

        assertEquals(1, shots.findDuplicateGroups().size)
        assertTrue(shots.findDuplicateGroups(burstWindow = 1.seconds).isEmpty())
        assertTrue(shots.findDuplicateGroups(sizeTolerance = 0.01).isEmpty())
    }

    @Test
    fun `nothing to compare yields no groups`() {
        assertTrue(emptyList<PhotoAsset>().findDuplicateGroups().isEmpty())
        assertTrue(listOf(photo("a")).findDuplicateGroups().isEmpty())
    }

    @Test
    fun `out of range thresholds are rejected`() {
        assertFailsWith<IllegalArgumentException> { listOf(photo("a")).findDuplicateGroups(burstWindow = (-1).seconds) }
        assertFailsWith<IllegalArgumentException> { listOf(photo("a")).findDuplicateGroups(sizeTolerance = 1.5) }
    }
}
