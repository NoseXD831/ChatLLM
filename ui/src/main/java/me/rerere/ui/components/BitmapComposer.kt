package me.rerere.ui.components

import android.app.Activity
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.drawToBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.roundToInt

private val MAX_HEIGHT = 10000.dp
private val MAX_WIDTH = 10000.dp

val LocalExportContext = staticCompositionLocalOf { false }

/** Layout and capture run on the UI thread. Supply a scope on Dispatchers.Main. */
class BitmapComposer(private val mainScope: CoroutineScope) {
    /** Omitted dimensions follow the content up to [MAX_WIDTH] and [MAX_HEIGHT]. */
    suspend fun composableToBitmap(
        activity: Activity,
        width: Dp? = null,
        height: Dp? = null,
        screenDensity: Density,
        content: @Composable () -> Unit
    ): Bitmap = suspendCancellableCoroutine { continuation ->
        mainScope.launch {
            val contentWidthInPixels = (screenDensity.density * (width ?: MAX_WIDTH).value).roundToInt()
            val contentHeightInPixels = (screenDensity.density * (height ?: MAX_HEIGHT).value).roundToInt()

            val composeViewContainer = FrameLayout(activity).apply {
                layoutParams = ViewGroup.LayoutParams(contentWidthInPixels, contentHeightInPixels)
                visibility = View.INVISIBLE
            }

            val composeView = ComposeView(activity).apply {
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                setContent {
                    CompositionLocalProvider(LocalExportContext provides true) {
                        content()
                    }
                }
            }

            composeViewContainer.addView(composeView)
            val decorView = activity.window.decorView as ViewGroup
            decorView.addView(composeViewContainer)

            // Scrollable content needs a finite bound even when a dimension is omitted.
            val widthMeasureSpecs = if (width == null) {
                View.MeasureSpec.AT_MOST
            } else {
                View.MeasureSpec.EXACTLY
            }

            val heightMeasureSpecs = if (height == null) {
                View.MeasureSpec.AT_MOST
            } else {
                View.MeasureSpec.EXACTLY
            }

            Handler(Looper.getMainLooper()).post {
                composeViewContainer.measure(
                    View.MeasureSpec.makeMeasureSpec(
                        contentWidthInPixels,
                        widthMeasureSpecs
                    ),
                    View.MeasureSpec.makeMeasureSpec(
                        contentHeightInPixels,
                        heightMeasureSpecs
                    )
                )

                composeViewContainer.layout(0, 0, contentWidthInPixels, contentHeightInPixels)

                // Async content may change the measured size after the first layout.
                Handler(Looper.getMainLooper()).postDelayed({
                    composeViewContainer.measure(
                        View.MeasureSpec.makeMeasureSpec(
                            contentWidthInPixels,
                            widthMeasureSpecs
                        ),
                        View.MeasureSpec.makeMeasureSpec(
                            contentHeightInPixels,
                            heightMeasureSpecs
                        )
                    )

                    val actualWidth = composeViewContainer.measuredWidth
                    val actualHeight = composeViewContainer.measuredHeight
                    composeViewContainer.layout(0, 0, actualWidth, actualHeight)

                    val bitmap = composeView.drawToBitmap()
                    continuation.resume(bitmap)

                    decorView.removeView(composeViewContainer)
                }, 100)
            }
        }
    }
}
