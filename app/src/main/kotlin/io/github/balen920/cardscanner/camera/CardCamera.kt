package io.github.balen920.cardscanner.camera

import android.util.Size
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation

/** The live camera picture. It fills its space, and tapping it focuses there. */
@Composable
fun CardCamera(
    analyzer: FrameAnalyzer,
    light: Boolean,
    zoom: Float,
    onReady: (hasLight: Boolean) -> Unit,
    onProblem: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var camera by remember { mutableStateOf<Camera?>(null) }
    val view = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    LaunchedEffect(owner) {
        val provider = try {
            ProcessCameraProvider.awaitInstance(context)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            onProblem()
            return@LaunchedEffect
        }
        // A card has nearly the same proportions as a 4:3 picture, so that wastes the fewest pixels.
        val shape = AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        val preview = Preview.Builder()
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(shape).build())
            .build()
        preview.setSurfaceProvider(view.surfaceProvider)
        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(shape)
                    // Collector numbers are barely a millimeter high; they need this many pixels.
                    .setResolutionStrategy(
                        ResolutionStrategy(Size(1920, 1440), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                    )
                    .build(),
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        analysis.setAnalyzer(FrameAnalyzer.executor, analyzer)
        provider.unbindAll()
        val opened = try {
            provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
        } catch (_: IllegalArgumentException) {
            null // no camera on the back
        } catch (_: IllegalStateException) {
            null
        }
        if (opened == null) {
            onProblem()
            return@LaunchedEffect
        }
        camera = opened
        onReady(opened.cameraInfo.hasFlashUnit())
        try {
            awaitCancellation()
        } finally {
            provider.unbind(preview, analysis)
        }
    }

    // The camera forgets both whenever the app goes to the background.
    LifecycleResumeEffect(camera, light, zoom) {
        camera?.run {
            cameraControl.enableTorch(light)
            cameraControl.setZoomRatio(zoom.coerceAtMost(cameraInfo.zoomState.value?.maxZoomRatio ?: 1f))
        }
        onPauseOrDispose { }
    }

    AndroidView(
        factory = { view },
        modifier = modifier.pointerInput(camera) {
            detectTapGestures { place ->
                val point = view.meteringPointFactory.createPoint(place.x, place.y)
                camera?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(point).build())
            }
        },
    )
}
