package org.mobileofficefree.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Documents shorter than this are gone through by scrolling alone. */
internal const val SCROLLER_FROM_PAGES = 8

/** The handle stays this long after the pages stop. */
private const val SCROLLER_STAYS_MS = 1_500L

/** A finger resting this long on the handle brings the page it is at. */
private const val SCROLLER_SETTLES_MS = 140L

private val HANDLE_HEIGHT = 52.dp

/** How far through a document of [pages] pages the list is: page [first] at the top, scrolled [offset] of its [size] pixels. 0–1. */
internal fun scrolledFraction(first: Int, offset: Int, size: Int, pages: Int): Float {
    if (pages < 2) return 0f
    val within = if (size > 0) (offset.toFloat() / size).coerceIn(0f, 1f) else 0f
    return ((first + within) / (pages - 1)).coerceIn(0f, 1f)
}

/** The page (from 0) at [fraction] of the way through a document of [pages] pages. */
internal fun pageAt(fraction: Float, pages: Int): Int =
    if (pages < 2) 0 else (fraction.coerceIn(0f, 1f) * (pages - 1)).roundToInt()

/**
 * A handle on the right edge of a long document's pages. It shows while they move and a moment
 * after; dragged, it goes through the whole document, saying which page it is at. The pages
 * follow when the finger rests or lifts, so those passed over are not drawn for nothing.
 * Screen readers do not see it: they have "Go to page" and the page panel.
 */
@Composable
internal fun BoxScope.PageScroller(list: LazyListState, pages: Int) {
    if (pages < SCROLLER_FROM_PAGES) return
    val scope = rememberCoroutineScope()
    var track by remember { mutableIntStateOf(0) }
    var dragging by remember { mutableStateOf(false) }
    var at by remember { mutableFloatStateOf(0f) }
    var shown by remember { mutableStateOf(false) }
    val moving = list.isScrollInProgress
    LaunchedEffect(moving, dragging) {
        if (moving || dragging) {
            shown = true
        } else {
            delay(SCROLLER_STAYS_MS)
            shown = false
        }
    }
    fun fraction(): Float {
        val size = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == list.firstVisibleItemIndex }?.size ?: 0
        return scrolledFraction(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset, size, pages)
    }
    // The page comes first, then the handle is let go: it does not jump back in between.
    fun settle() {
        scope.launch {
            list.scrollToItem(pageAt(at, pages))
            dragging = false
        }
    }
    val target = pageAt(at, pages)
    if (dragging) {
        LaunchedEffect(target) {
            delay(SCROLLER_SETTLES_MS)
            list.scrollToItem(target)
        }
    }
    AnimatedVisibility(
        visible = shown,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().onSizeChanged { track = it.height }.decorative(),
    ) {
        Box(Modifier.fillMaxHeight()) {
            Row(
                Modifier.align(Alignment.TopEnd).offset {
                    val room = (track - HANDLE_HEIGHT.roundToPx()).coerceAtLeast(0)
                    IntOffset(0, ((if (dragging) at else fraction()) * room).roundToInt())
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (dragging) {
                    Text(
                        stringResource(R.string.page_counter, target + 1, pages),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        modifier = Modifier.shadow(4.dp, Bado.shapes.control).clip(Bado.shapes.control)
                            .background(MaterialTheme.colorScheme.inverseSurface).padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                }
                // A wider place to take hold of than the tab that is seen.
                Box(
                    Modifier.size(width = 40.dp, height = HANDLE_HEIGHT).pointerInput(pages) {
                        val room = { (track - HANDLE_HEIGHT.roundToPx()).coerceAtLeast(1) }
                        detectVerticalDragGestures(
                            onDragStart = {
                                at = fraction()
                                dragging = true
                            },
                            onDragEnd = { settle() },
                            onDragCancel = { settle() },
                        ) { change, dy ->
                            change.consume()
                            at = (at + dy / room()).coerceIn(0f, 1f)
                        }
                    },
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    val shape = RoundedCornerShape(topStart = 14.dp, bottomStart = 14.dp)
                    Column(
                        Modifier.shadow(3.dp, shape).clip(shape).background(MaterialTheme.colorScheme.primaryContainer).size(width = 26.dp, height = HANDLE_HEIGHT),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(BadoIcons.ChevronUp, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                        Icon(BadoIcons.ChevronDown, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
            }
        }
    }
}
