package pikto.sample

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import pikto.PhotoAsset
import pikto.images.ImageSize
import pikto.images.LivePhotoBadge
import pikto.images.PhotoImage
import pikto.images.rememberDepthMap
import pikto.images.rememberDownloadProgress
import pikto.video.VideoPlayer
import pikto.video.VideoScale
import pikto.video.rememberVideoPlaybackState
import kotlin.math.absoluteValue

/**
 * Full-screen viewer: swipe between assets, play the clips, tap to hide the chrome.
 *
 * ### One player for the whole screen
 * The player is mounted once, outside the pager, and the asset id is swapped underneath it.
 * Building and releasing a player is main-thread work measured in hundreds of milliseconds on
 * both platforms, so a player per page would stutter the swipe it exists to serve.
 *
 * ### It only takes up space on a video page
 * The player is a real platform view, and on iOS that means a hole cut in the Compose canvas
 * rather than something drawn into it. A full-screen player left in the layout over a photo page
 * therefore covers the photo with the window background, whatever `isVisible` says. So the player
 * stays in the composition — no rebuild — but collapses to nothing when the page is not a video.
 *
 * ### A still underneath, always
 * Every page draws its own full-size photo, including video pages. The player is hidden until it
 * reports a first frame, so what the user sees during the hand-over is the poster rather than a
 * black rectangle. That flash is the most common bug in a viewer that handles video.
 */
@Composable
fun ViewerScreen(
    assets: List<PhotoAsset>,
    initialIndex: Int,
    onClose: () -> Unit,
    onDelete: (String) -> Unit,
    loadBurst: suspend (String) -> List<PhotoAsset>,
    modifier: Modifier = Modifier,
) {
    if (assets.isEmpty()) return

    val pagerState = rememberPagerState(
        initialPage = initialIndex.coerceIn(0, assets.lastIndex),
        pageCount = { assets.size },
    )
    val current = assets.getOrNull(pagerState.currentPage) ?: return
    val next = assets.getOrNull(pagerState.currentPage + 1)

    // A Live Photo plays its motion only while it is held down, the way Photos does it.
    var isHoldingLive by remember(current.id) { mutableStateOf(false) }
    val playerAssetId = when {
        current.isVideo -> current.id
        current.isLive && isHoldingLive -> current.id
        else -> null
    }
    val playback = rememberVideoPlaybackState(playerAssetId)

    var showDepth by remember(current.id) { mutableStateOf(false) }
    var openBurstFrame by remember(current.id) { mutableStateOf<PhotoAsset?>(null) }
    val burstFrames by produceState(emptyList<PhotoAsset>(), current.burstId) {
        value = current.burstId?.let { loadBurst(it) }.orEmpty()
    }

    var chromeVisible by remember { mutableStateOf(true) }
    // Any move to another asset brings the chrome back, so the counter and the scrubber are never
    // hidden at the moment they change.
    LaunchedEffect(pagerState.currentPage) { chromeVisible = true }

    Box(modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(
            state = pagerState,
            // Tap-to-toggle lives on the pager, not on the root: on the root it sits under the
            // chrome and eats the taps meant for the buttons drawn on top of it.
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(current.id) {
                    detectTapGestures(
                        onTap = { chromeVisible = !chromeVisible },
                        onLongPress = { if (current.isLive) isHoldingLive = true },
                        onPress = {
                            tryAwaitRelease()
                            isHoldingLive = false
                        },
                    )
                },
        ) { page ->
            val asset = assets[page]
            // Pages ease back and fade as they leave, so a swipe reads as depth rather than as a
            // strip of photos sliding past.
            val offset = ((page - pagerState.currentPage) +
                pagerState.currentPageOffsetFraction).absoluteValue
            PhotoImage(
                asset = asset,
                size = ImageSize.Full,
                contentDescription = if (asset.isVideo) "Video" else "Photo",
                contentScale = ContentScale.Fit,
                // Drawn under the top bar instead, where Photos puts it and the bar cannot cover it.
                showLiveBadge = false,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val scale = lerp(1f, 0.86f, offset.coerceIn(0f, 1f))
                        scaleX = scale
                        scaleY = scale
                        alpha = lerp(1f, 0.4f, offset.coerceIn(0f, 1f))
                    },
                placeholder = {
                    // The thumbnail is already decoded and cached from the grid, so this paints
                    // immediately and the full-size decode swaps in behind it.
                    PhotoImage(
                        assetId = asset.id,
                        size = GridThumbnail,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                    // Only ever non-null on iOS, for an original that lives in iCloud.
                    rememberDownloadProgress(asset.id)?.let { progress ->
                        DownloadingLabel(progress, Modifier.align(Alignment.Center))
                    }
                },
            )
        }

        // Visibility is applied to the platform view itself, not through the Compose tree, which
        // is why it is a parameter rather than a modifier. Settling the pager first keeps the
        // surface off screen while pages are sliding past it.
        val isSettled = !pagerState.isScrollInProgress
        //
        // The same player plays a Live Photo's motion: handed a Live Photo's id, it plays the video
        // the photo carries.
        VideoPlayer(
            assetId = playerAssetId,
            state = playback,
            isVisible = playerAssetId != null && isSettled && playback.hasRenderedFirstFrame,
            modifier = if (playerAssetId != null) Modifier.fillMaxSize() else Modifier.size(0.dp),
            // Buffer the next clip while this one plays, so reaching it is a hand-over.
            nextAssetId = next?.id?.takeIf { next.isVideo },
            scale = VideoScale.FIT,
            // A Live Photo plays through once and holds its last frame, as Photos does.
            repeat = current.isVideo,
        )

        playback.downloadProgress?.let { progress ->
            DownloadingLabel(progress, Modifier.align(Alignment.Center))
        }

        if (showDepth) {
            DepthOverlay(current.id, Modifier.fillMaxSize())
        }

        openBurstFrame?.let { frame ->
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .pointerInput(frame.id) { detectTapGestures { openBurstFrame = null } },
            ) {
                PhotoImage(
                    assetId = frame.id,
                    size = ImageSize.Full,
                    contentDescription = "Burst frame",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { -it },
            exit = fadeOut(tween(140)) + slideOutVertically(tween(200)) { -it },
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Column {
                TopChrome(
                    asset = current,
                    position = pagerState.currentPage + 1,
                    total = assets.size,
                    isShowingDepth = showDepth,
                    onToggleDepth = { showDepth = !showDepth },
                    onClose = onClose,
                    onDelete = { onDelete(current.id) },
                )
                if (current.isLive) {
                    LivePhotoBadge(Modifier.padding(start = 12.dp, top = 8.dp))
                }
            }
        }

        AnimatedVisibility(
            visible = chromeVisible && burstFrames.size > 1,
            enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it },
            exit = fadeOut(tween(140)) + slideOutVertically(tween(200)) { it },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            BurstStrip(
                frames = burstFrames,
                openFrameId = openBurstFrame?.id,
                onOpen = { frame -> openBurstFrame = frame.takeUnless { it.id == openBurstFrame?.id } },
            )
        }

        AnimatedVisibility(
            visible = chromeVisible && current.isVideo,
            enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it },
            exit = fadeOut(tween(140)) + slideOutVertically(tween(200)) { it },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            VideoScrubber(
                state = playback,
                modifier = Modifier
                    .safeDrawingPadding()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            )
        }
    }
}

private fun lerp(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction

/** The depth map over the photo, near bright and far dark, as Pikto reports it on both platforms. */
@Composable
private fun DepthOverlay(assetId: String, modifier: Modifier = Modifier) {
    val depthMap = rememberDepthMap(assetId)
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        if (depthMap == null) {
            Text("Reading depth…", color = Color.White)
        } else {
            Image(
                bitmap = depthMap,
                contentDescription = "Depth map",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** Every frame of the burst, oldest first. Tap one to look at it, tap it again to go back. */
@Composable
private fun BurstStrip(
    frames: List<PhotoAsset>,
    openFrameId: String?,
    onOpen: (PhotoAsset) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.42f))
            .safeDrawingPadding()
            .padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(frames, key = PhotoAsset::id) { frame ->
            PhotoImage(
                assetId = frame.id,
                size = GridThumbnail,
                contentDescription = "Burst frame",
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .then(
                        if (frame.id == openFrameId) {
                            Modifier.border(2.dp, Color.White, RoundedCornerShape(4.dp))
                        } else {
                            Modifier
                        },
                    )
                    .clickable { onOpen(frame) },
            )
        }
    }
}

@Composable
private fun DownloadingLabel(progress: Float, modifier: Modifier = Modifier) {
    Text(
        text = "Downloading from iCloud ${(progress * 100).toInt()}%",
        color = Color.White,
        style = MaterialTheme.typography.labelLarge,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

@Composable
private fun TopChrome(
    asset: PhotoAsset,
    position: Int,
    total: Int,
    isShowingDepth: Boolean,
    onToggleDepth: () -> Unit,
    onClose: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.42f))
            .safeDrawingPadding()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onClose) { Text("Close", color = Color.White) }
        Spacer(Modifier.weight(1f))
        if (asset.hasDepth) {
            TextButton(onClick = onToggleDepth) {
                Text(if (isShowingDepth) "Photo" else "Depth", color = Color.White)
            }
        }
        // The single-asset delete. Same system confirmation sheet as the batch one in the grid.
        TextButton(onClick = onDelete) { Text("Delete", color = Color.White) }
        Spacer(Modifier.size(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = "$position of $total",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
            )
            Text(
                text = buildString {
                    append("${asset.width}×${asset.height}")
                    asset.sizeBytes?.let { append(" · ${formatBytes(it)}") }
                    asset.kindLabel()?.let { append(" · $it") }
                },
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.7f),
                textAlign = TextAlign.End,
            )
        }
        Spacer(Modifier.size(4.dp))
    }
}
