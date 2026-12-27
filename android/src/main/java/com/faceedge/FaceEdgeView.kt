package com.faceedge

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.LifecycleEventListener
import com.facebook.react.bridge.WritableMap
import com.facebook.react.uimanager.ThemedReactContext
import com.facebook.react.uimanager.UIManagerHelper
import com.facebook.react.uimanager.events.Event
import com.faceedge.camera.FrameSource
import com.faceedge.ml.Face
import com.faceedge.ml.LivenessScore
import com.faceedge.ml.RgbaImage
import com.faceedge.pipeline.FacePipeline
import com.faceedge.pipeline.HeadTurnChallenge
import com.faceedge.pipeline.Mode
import com.faceedge.pipeline.PipelineListener
import com.faceedge.pipeline.Quality
import com.faceedge.pipeline.ScreenFlash
import com.faceedge.pipeline.SessionConfig
import com.faceedge.store.Template

@SuppressLint("ViewConstructor")
class FaceEdgeView(private val reactContext: ThemedReactContext) :
  FrameLayout(reactContext), PipelineListener, LifecycleEventListener {

  /** Set by the view manager; applied together in [applyProps]. */
  var pending = SessionConfig()
  var front = true
  var resetKey = 0

  private val previewView = PreviewView(reactContext).apply {
    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
    scaleType = PreviewView.ScaleType.FILL_CENTER
  }
  private var applied: Triple<SessionConfig, Boolean, Int>? = null
  private var cameraFront: Boolean? = null

  // Written on the main thread, read on the engine thread.
  @Volatile private var config = SessionConfig()
  @Volatile private var version = 0

  // Engine thread only.
  private var pipeline: FacePipeline? = null
  private var pipelineEngine: Engine? = null
  private var pipelineVersion = -1
  private var lastErrorAt = 0L

  private val frames = FrameSource(
    reactContext, previewView, Engine.executor,
    intervalMs = ::frameInterval, onFrame = ::onFrame, onError = ::onCameraError,
  )

  init {
    addView(previewView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
  }

  fun applyProps() {
    val next = Triple(pending, front, resetKey)
    if (next == applied) return
    applied = next
    config = pending
    version++
    hideFlash()
    updateCamera()
  }

  private fun updateCamera() {
    val wanted = if (isAttachedToWindow && config.mode != Mode.IDLE) front else null
    keepScreenOn = wanted != null
    if (wanted == cameraFront) return
    if (wanted == null) {
      cameraFront = null
      frames.stop()
      return
    }
    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
      onFailure("camera-permission", "Camera permission has not been granted")
      return
    }
    val owner = reactContext.currentActivity as? LifecycleOwner
    if (owner == null) {
      onFailure("camera-unavailable", "No activity to attach the camera to")
      return
    }
    cameraFront = wanted
    frames.start(owner, wanted)
  }

  /** Slows down when nobody has been in view for a while, to save heat and battery. */
  private fun frameInterval(): Long {
    val base = Engine.current?.options?.frameIntervalMs ?: 100
    val last = pipeline?.lastFaceMs ?: 0
    val idle = last > 0 && android.os.SystemClock.elapsedRealtime() - last > 10_000
    return if (idle) maxOf(base, 300) else base
  }

  private fun onFrame(image: RgbaImage, nowMs: Long) {
    val engine = Engine.current ?: return
    val v = version
    if (pipeline == null || pipelineEngine !== engine || pipelineVersion != v) {
      pipeline = FacePipeline(engine.models, engine.index, config, engine.options.match, this, engine.diagnostics)
      pipelineEngine = engine
      pipelineVersion = v
    }
    pipeline?.process(image, nowMs)
  }

  private fun onCameraError(code: String, message: String) {
    val now = android.os.SystemClock.elapsedRealtime()
    if (now - lastErrorAt < 2000) return // the same error can repeat on every frame
    lastErrorAt = now
    onFailure(code, message)
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    reactContext.addLifecycleEventListener(this)
    updateCamera()
  }

  override fun onDetachedFromWindow() {
    reactContext.removeLifecycleEventListener(this)
    super.onDetachedFromWindow()
    cameraFront = null
    keepScreenOn = false
    hideFlash()
    frames.stop()
  }

  /** The user may have just granted the camera permission in a dialog or in Settings. */
  override fun onHostResume() = updateCamera()
  override fun onHostPause() = Unit
  override fun onHostDestroy() = Unit

  // React Native lays out only its own views, so size the native preview here.
  override fun requestLayout() {
    super.requestLayout()
    post {
      measure(
        MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY)
      )
      layout(left, top, right, bottom)
    }
  }

  private var flashView: View? = null
  private val hideFlashLater = Runnable { hideFlash() }

  /** Covers the whole window: the more of the screen that lights up, the clearer the reflection. */
  private fun showFlash(color: Int) {
    if (!isAttachedToWindow) return
    val root = rootView as? ViewGroup ?: return
    val overlay = flashView ?: View(context).also {
      flashView = it
      root.addView(it, ViewGroup.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
      it.measure(
        MeasureSpec.makeMeasureSpec(root.width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(root.height, MeasureSpec.EXACTLY)
      )
      it.layout(0, 0, root.width, root.height)
      frames.lockColors(true)
      setBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL)
    }
    overlay.setBackgroundColor(color)
    // Never leave the screen covered if the camera stops delivering frames.
    removeCallbacks(hideFlashLater)
    postDelayed(hideFlashLater, 6000)
  }

  private fun hideFlash() {
    removeCallbacks(hideFlashLater)
    val overlay = flashView ?: return
    flashView = null
    (overlay.parent as? ViewGroup)?.removeView(overlay)
    frames.lockColors(false)
    setBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
  }

  private fun setBrightness(value: Float) {
    val window = reactContext.currentActivity?.window ?: return
    window.attributes = window.attributes.apply { screenBrightness = value }
  }

  override fun onFlashColor(color: ScreenFlash.Color?) {
    post { if (color == null) hideFlash() else showFlash(color.argb) }
  }

  override fun onFlashFinished(flash: ScreenFlash) {
    if (BuildConfig.DEBUG) Log.i(
      "FaceEdge", "flash ${flash.state} correlation=%.2f gain=%.3f similarity=%.2f".format(flash.correlation, flash.gain, flash.similarity)
    )
    val passed = flash.state == ScreenFlash.State.PASSED
    emit("topLivenessPrompt") { putString("prompt", if (passed) "passed" else "flash-failed") }
  }

  override fun onQuality(quality: Quality) = emit("topFaceQuality") { putString("quality", quality.code) }

  override fun onLivenessScore(score: LivenessScore, face: Face) {
    if (BuildConfig.DEBUG) Log.i("FaceEdge", "liveness context=%.2f texture=%.2f width=%.0f".format(score.context, score.texture, face.width))
  }

  override fun onLivenessPrompt(step: HeadTurnChallenge.Step) =
    emit("topLivenessPrompt") { putString("prompt", step.code) }

  override fun onEnrollProgress(captured: Int, required: Int) = emit("topEnrollProgress") {
    putInt("captured", captured)
    putInt("required", required)
  }

  override fun onEnrollComplete(groupId: String, userId: String, template: Template) {
    val engine = Engine.current ?: return
    try {
      engine.save(groupId, userId, template)
    } catch (e: Exception) {
      return onFailure("storage-failed", e.message ?: "Could not save the enrolment")
    }
    emit("topEnrolled") {
      putString("userId", userId)
      putString("groupId", groupId)
      putInt("samples", template.count)
    }
  }

  override fun onDuplicate(userId: String, existingUserId: String, score: Float) = emit("topFaceDuplicate") {
    putString("userId", userId)
    putString("existingUserId", existingUserId)
    putDouble("score", score.toDouble())
  }

  override fun onResult(status: String, userId: String?, score: Float, candidates: List<String>) = emit("topFaceResult") {
    putString("status", status)
    putString("userId", userId ?: "")
    putDouble("score", score.toDouble())
    putArray("candidates", Arguments.createArray().apply { candidates.forEach { pushString(it) } })
  }

  override fun onFailure(code: String, message: String) = emit("topFaceError") {
    putString("code", code)
    putString("message", message)
  }

  private fun emit(name: String, fill: WritableMap.() -> Unit) {
    val data = Arguments.createMap().apply(fill)
    post {
      UIManagerHelper.getEventDispatcherForReactTag(reactContext, id)
        ?.dispatchEvent(ViewEvent(UIManagerHelper.getSurfaceId(this), id, name, data))
    }
  }

  private class ViewEvent(surfaceId: Int, viewId: Int, private val event: String, private val data: WritableMap) :
    Event<ViewEvent>(surfaceId, viewId) {
    override fun getEventName() = event
    override fun getEventData() = data
    override fun canCoalesce() = false
  }
}
