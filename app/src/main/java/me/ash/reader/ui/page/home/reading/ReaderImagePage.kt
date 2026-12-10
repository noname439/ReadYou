package me.ash.reader.ui.page.home.reading

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.ContextCompat
import androidx.core.view.HapticFeedbackConstantsCompat
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import me.ash.reader.R
import me.ash.reader.ui.ext.extractDomain
import me.ash.reader.ui.ext.showToast
import me.saket.telephoto.zoomable.ZoomSpec
import org.jsoup.Jsoup
import me.saket.telephoto.zoomable.ZoomableContentLocation
import me.saket.telephoto.zoomable.rememberZoomableState
import me.saket.telephoto.zoomable.zoomable

data class ImageData(val imageUrl: String = "", val altText: String = "")

/** The photos of an article, in order, and which one was tapped. */
data class ImageGallery(val images: List<ImageData>, val initialIndex: Int) {
    companion object {
        /**
         * The photos of the article [html] for a tap on [tapped]: every photo in the article, so
         * that the viewer can swipe through them, starting at the tapped one.
         */
        fun forTap(html: String, baseUrl: String?, tapped: ImageData): ImageGallery {
            val images =
                runCatching {
                        Jsoup.parse(html, baseUrl ?: "")
                            .select("img")
                            .mapNotNull { img ->
                                val src = img.absUrl("src").ifBlank { img.attr("src") }
                                if (src.isBlank() || src.startsWith("data:")) null
                                else ImageData(src, img.attr("alt"))
                            }
                            .distinctBy { it.imageUrl }
                    }
                    .getOrDefault(emptyList())
            val index = images.indexOfFirst { sameImage(it.imageUrl, tapped.imageUrl) }
            if (index < 0) return ImageGallery(listOf(tapped), 0)
            return ImageGallery(
                images.toMutableList().also { it[index] = tapped },
                index,
            )
        }

        private fun sameImage(a: String, b: String): Boolean =
            a == b || a.substringAfter("//") == b.substringAfter("//")
    }
}

@Composable
fun ReaderImageViewer(
    imageData: ImageData,
    onDownloadImage: (String) -> Unit,
    onDismissRequest: () -> Unit = {},
) = ReaderImageViewer(ImageGallery(listOf(imageData), 0), onDownloadImage, onDismissRequest)

/** Full-screen photos: swipe sideways to move through the article's photos, pinch to zoom. */
@Composable
fun ReaderImageViewer(
    gallery: ImageGallery,
    onDownloadImage: (String) -> Unit,
    onDismissRequest: () -> Unit = {},
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties =
            DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            val view = LocalView.current
            val context = LocalContext.current

            val dialogWindowProvider = view.parent as? DialogWindowProvider
            dialogWindowProvider?.window?.setDimAmount(1f)

            val images = gallery.images.ifEmpty { listOf(ImageData()) }
            val pagerState =
                rememberPagerState(
                    initialPage = gallery.initialIndex.coerceIn(0, images.size - 1),
                    pageCount = { images.size },
                )
            val imageData = images[pagerState.currentPage.coerceIn(0, images.size - 1)]

            var expanded by remember { mutableStateOf(false) }

            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                beyondViewportPageCount = 1,
                pageSpacing = 16.dp,
                key = { it },
            ) { page ->
                val image = images[page]
                val zoomableState = rememberZoomableState(zoomSpec = ZoomSpec(maxZoomFactor = 4f))
                val painter =
                    rememberAsyncImagePainter(
                        ImageRequest.Builder(LocalContext.current)
                            .addHeader("Referer", image.imageUrl.extractDomain() ?: "")
                            .data(data = image.imageUrl)
                            .build()
                    )

                LaunchedEffect(painter.intrinsicSize) {
                    zoomableState.setContentLocation(
                        ZoomableContentLocation.scaledInsideAndCenterAligned(painter.intrinsicSize)
                    )
                }

                // Zoomed-in photos go back to full view when swiped away.
                LaunchedEffect(pagerState.settledPage) {
                    if (pagerState.settledPage != page) zoomableState.resetZoom(animationSpec = snap())
                }

                Image(
                    painter = painter,
                    contentDescription = image.altText,
                    modifier =
                        Modifier.zoomable(
                                state = zoomableState,
                                clipToBounds = true,
                                onClick = { onDismissRequest() },
                                onLongClick = { expanded = true },
                            )
                            .fillMaxSize(),
                    alignment = Alignment.Center,
                    contentScale = ContentScale.Inside,
                )
            }

            if (images.size > 1) {
                Text(
                    text = "${pagerState.currentPage + 1} / ${images.size}",
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    modifier =
                        Modifier.align(Alignment.BottomCenter)
                            .safeDrawingPadding()
                            .padding(bottom = 16.dp)
                            .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(50))
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }

            val launcher =
                rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission(),
                    onResult = { result ->
                        if (result) {
                            onDownloadImage(imageData.imageUrl)
                        } else {
                            context.showToast(context.getString(R.string.permission_denied))
                        }
                    },
                )

            Row(
                modifier = Modifier.fillMaxWidth().safeDrawingPadding().align(Alignment.TopCenter),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstantsCompat.KEYBOARD_TAP)
                        onDismissRequest()
                    },
                    colors =
                        IconButtonDefaults.iconButtonColors(
                            containerColor = Color.Black.copy(alpha = 0.5f),
                            contentColor = Color.White,
                        ),
                    modifier = Modifier.padding(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(id = R.string.close),
                    )
                }

                Spacer(Modifier.weight(1f))

                Box(modifier = Modifier.wrapContentSize(Alignment.TopEnd)) {
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        DropdownMenuItem(
                            text = { Text(text = stringResource(id = R.string.save)) },
                            onClick = {
                                val isStoragePermissionGranted =
                                    ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.WRITE_EXTERNAL_STORAGE,
                                    ) == PackageManager.PERMISSION_GRANTED

                                if (Build.VERSION.SDK_INT > 28 || isStoragePermissionGranted) {
                                    onDownloadImage(imageData.imageUrl)
                                } else {
                                    launcher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                                }
                                expanded = false
                            },
                        )
                    }
                    IconButton(
                        onClick = { expanded = true },
                        colors =
                            IconButtonDefaults.iconButtonColors(
                                containerColor = Color.Black.copy(alpha = 0.5f),
                                contentColor = Color.White,
                            ),
                        modifier = Modifier.padding(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MoreHoriz,
                            contentDescription = stringResource(id = R.string.more),
                        )
                    }
                }
            }
        }
    }
}
