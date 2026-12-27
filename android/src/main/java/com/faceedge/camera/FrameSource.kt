package com.faceedge.camera

import android.content.Context
import android.hardware.camera2.CaptureRequest
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.faceedge.ml.RgbaImage
import java.util.concurrent.Executor

/** Camera preview plus a stream of upright RGBA frames. Only the newest frame is ever kept. */
class FrameSource(
  private val context: Context,
  private val previewView: PreviewView,
  private val executor: Executor,
  /** Minimum time between analysed frames. */
  private val intervalMs: () -> Long,
  private val onFrame: (RgbaImage, Long) -> Unit,
  private val onError: (String, String) -> Unit,
) {
  private var provider: ProcessCameraProvider? = null
  private var preview: Preview? = null
  private var analysis: ImageAnalysis? = null
  private var camera: Camera? = null
  private var generation = 0
  private var buffer = ByteArray(0)
  private var lastFrame = 0L

  /** Main thread only. */
  fun start(owner: LifecycleOwner, front: Boolean) {
    stop()
    val mine = generation
    val future = ProcessCameraProvider.getInstance(context)
    future.addListener({
      if (mine != generation) return@addListener
      try {
        bind(future.get(), owner, front)
      } catch (e: Exception) {
        onError("camera-unavailable", e.message ?: "Could not open the camera")
      }
    }, ContextCompat.getMainExecutor(context))
  }

  private fun bind(p: ProcessCameraProvider, owner: LifecycleOwner, front: Boolean) {
    val wanted = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
    val other = if (front) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
    val selector = if (p.hasCamera(wanted)) wanted else other
    val newPreview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
    val newAnalysis = ImageAnalysis.Builder()
      .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
      .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
      .setOutputImageRotationEnabled(true)
      .setResolutionSelector(
        ResolutionSelector.Builder()
          .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
          .setResolutionStrategy(
            ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
          )
          .build()
      )
      .build()
    newAnalysis.setAnalyzer(executor, ::analyze)
    camera = p.bindToLifecycle(owner, selector, newPreview, newAnalysis)
    provider = p
    preview = newPreview
    analysis = newAnalysis
  }

  private fun analyze(proxy: ImageProxy) {
    proxy.use {
      val now = SystemClock.elapsedRealtime()
      if (now - lastFrame < intervalMs()) return
      lastFrame = now
      try {
        onFrame(copy(it), now)
      } catch (e: Exception) {
        onError("processing-failed", e.message ?: e.javaClass.simpleName)
      }
    }
  }

  private fun copy(p: ImageProxy): RgbaImage {
    val plane = p.planes[0]
    val row = p.width * 4
    val size = row * p.height
    if (buffer.size != size) buffer = ByteArray(size)
    val src = plane.buffer
    src.rewind()
    if (plane.rowStride == row) src.get(buffer, 0, size)
    else for (y in 0 until p.height) {
      src.position(y * plane.rowStride)
      src.get(buffer, y * row, row)
    }
    return RgbaImage(p.width, p.height, buffer)
  }

  /** Stops the camera from correcting away the colours of a screen flash. Main thread only. */
  @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
  fun lockColors(locked: Boolean) {
    val control = camera?.cameraControl ?: return
    try {
      Camera2CameraControl.from(control).setCaptureRequestOptions(
        CaptureRequestOptions.Builder()
          .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, locked)
          .setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, locked)
          .build()
      )
    } catch (e: IllegalArgumentException) {
      Log.w("FaceEdge", "This camera cannot lock colours", e)
    }
  }

  /** Main thread only. Releases only this view's use cases, not the host app's. */
  fun stop() {
    generation++
    analysis?.clearAnalyzer()
    val bound = listOfNotNull(preview, analysis)
    if (bound.isNotEmpty()) provider?.unbind(*bound.toTypedArray())
    preview = null
    analysis = null
    camera = null
  }
}
