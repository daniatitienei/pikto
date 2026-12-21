package pikto

import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** How sure [findDuplicateGroups] is that the assets in a [DuplicateGroup] are the same picture. */
public enum class DuplicateTier {
    /**
     * Same dimensions and the same file size to the byte. Nearly always one file saved twice:
     * a re-download, a re-share or a copy. Safe to pre-select for deletion, keeping one.
     */
    EXACT,

    /**
     * Same dimensions, taken within the burst window of each other and within the size tolerance.
     * Typically a burst or several attempts at one shot: alike, but not the same file, so leave the
     * choice of which to keep to the user.
     */
    SIMILAR,
}

/**
 * Assets that [findDuplicateGroups] considers copies or near copies of one another.
 *
 * @property assets At least two, oldest first.
 */
public data class DuplicateGroup(
    val tier: DuplicateTier,
    val assets: List<PhotoAsset>,
) {
    public companion object {
        /**
         * Burst shots land a few frames per second apart. Five seconds spans a manual multi-shot
         * ("took six photos of the same thing") without bleeding into an unrelated later scene.
         */
        public val DefaultBurstWindow: Duration = 5.seconds

        /**
         * Re-saving or re-sharing an image shifts its encoded size by a percent or two. A larger
         * difference more likely means different content that happens to share dimensions.
         */
        public const val DefaultSizeTolerance: Double = 0.03
    }
}

/**
 * Groups duplicate and near-duplicate photos, using metadata only: dimensions, file size and
 * capture time. No pixel is decoded, so this is cheap enough to run over a whole library on every
 * refresh. It is one pass bucketing by dimensions, then a sort and a linear sweep per bucket.
 *
 * ```kotlin
 * val groups = library.loadAll(MediaQuery.Images).findDuplicateGroups()
 * val safeToDelete = groups
 *     .filter { it.tier == DuplicateTier.EXACT }
 *     .flatMap { it.assets.drop(1) }
 * ```
 *
 * Being metadata only, it catches copies and bursts, not the same scene shot at a different
 * resolution or an edited version of a photo.
 *
 * Skipped, and so never in a group:
 * - Videos: file size against dimensions says little about whether two clips match.
 * - Assets whose [PhotoAsset.sizeBytes] is not known. On iOS sizes arrive after the assets, so
 *   run this on the final [collectAssets] emission or on [loadAll], with
 *   [MediaQuery.includeSizes] left on. Comparing unknown sizes would only produce false matches.
 * - Assets the platform reported no dimensions for, for the same reason.
 *
 * Every asset lands in at most one group. [DuplicateTier.EXACT] is decided first, and
 * [DuplicateTier.SIMILAR] only considers what is left.
 *
 * @param burstWindow How far apart two consecutive shots can be and still count as one burst.
 *   Each shot is compared with the one before it rather than with the first of the group, so a
 *   long burst can drift past this window overall.
 * @param sizeTolerance How far apart two burst shots' file sizes can be, as a fraction of the
 *   larger one. `0.03` is three percent.
 * @return Groups whose newest member is newest come first. Flatten with
 *   `flatMap { it.assets }` to review near-identical shots back to back.
 */
public fun Iterable<PhotoAsset>.findDuplicateGroups(
    burstWindow: Duration = DuplicateGroup.DefaultBurstWindow,
    sizeTolerance: Double = DuplicateGroup.DefaultSizeTolerance,
): List<DuplicateGroup> {
    require(!burstWindow.isNegative()) { "burstWindow must not be negative, was $burstWindow" }
    require(sizeTolerance in 0.0..1.0) { "sizeTolerance must be in 0.0..1.0, was $sizeTolerance" }

    return filter(::isComparable)
        .groupBy { it.width to it.height }
        .values
        .flatMap { sameDimensions -> groupsWithinDimensions(sameDimensions, burstWindow, sizeTolerance) }
        .sortedByDescending { group -> group.assets.maxOf(PhotoAsset::createdAt) }
}

private fun isComparable(asset: PhotoAsset): Boolean =
    !asset.isVideo && (asset.sizeBytes ?: 0L) > 0L && asset.width > 0 && asset.height > 0

private fun groupsWithinDimensions(
    sameDimensions: List<PhotoAsset>,
    burstWindow: Duration,
    sizeTolerance: Double,
): List<DuplicateGroup> {
    val exactGroups = sameDimensions
        .groupBy { it.sizeBytes }
        .values
        .filter { it.size >= 2 }
        .map { sameSize -> DuplicateGroup(DuplicateTier.EXACT, sameSize.sortedBy(PhotoAsset::createdAt)) }

    val inExactGroup = exactGroups.flatMapTo(HashSet()) { group -> group.assets.map(PhotoAsset::id) }
    val remaining = sameDimensions
        .filterNot { it.id in inExactGroup }
        .sortedBy(PhotoAsset::createdAt)

    return exactGroups + burstGroups(remaining, burstWindow, sizeTolerance)
}

private fun burstGroups(
    sortedByTime: List<PhotoAsset>,
    burstWindow: Duration,
    sizeTolerance: Double,
): List<DuplicateGroup> {
    val groups = mutableListOf<DuplicateGroup>()
    var current = mutableListOf<PhotoAsset>()

    for (asset in sortedByTime) {
        val previous = current.lastOrNull()
        if (previous != null && !isSameBurst(previous, asset, burstWindow, sizeTolerance)) {
            if (current.size >= 2) groups += DuplicateGroup(DuplicateTier.SIMILAR, current)
            current = mutableListOf()
        }
        current += asset
    }
    if (current.size >= 2) groups += DuplicateGroup(DuplicateTier.SIMILAR, current)

    return groups
}

private fun isSameBurst(
    earlier: PhotoAsset,
    later: PhotoAsset,
    burstWindow: Duration,
    sizeTolerance: Double,
): Boolean {
    val earlierSize = earlier.sizeBytes ?: return false
    val laterSize = later.sizeBytes ?: return false
    val larger = maxOf(earlierSize, laterSize).toDouble()
    return later.createdAt - earlier.createdAt <= burstWindow &&
        abs(earlierSize - laterSize) <= larger * sizeTolerance
}
