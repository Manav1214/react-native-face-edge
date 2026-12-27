package com.faceedge

import com.facebook.react.module.annotations.ReactModule
import com.facebook.react.uimanager.SimpleViewManager
import com.facebook.react.uimanager.ThemedReactContext
import com.facebook.react.uimanager.ViewManagerDelegate
import com.facebook.react.uimanager.annotations.ReactProp
import com.facebook.react.viewmanagers.FaceEdgeViewManagerDelegate
import com.facebook.react.viewmanagers.FaceEdgeViewManagerInterface
import com.faceedge.pipeline.LivenessMode
import com.faceedge.pipeline.Mode

@ReactModule(name = FaceEdgeViewManager.NAME)
class FaceEdgeViewManager : SimpleViewManager<FaceEdgeView>(), FaceEdgeViewManagerInterface<FaceEdgeView> {
  private val delegate: ViewManagerDelegate<FaceEdgeView> = FaceEdgeViewManagerDelegate(this)

  override fun getDelegate() = delegate
  override fun getName() = NAME
  override fun createViewInstance(context: ThemedReactContext) = FaceEdgeView(context)

  override fun onAfterUpdateTransaction(view: FaceEdgeView) {
    super.onAfterUpdateTransaction(view)
    view.applyProps()
  }

  @ReactProp(name = "mode")
  override fun setMode(view: FaceEdgeView, value: String?) = view.update {
    copy(mode = Mode.entries.find { it.name.equals(value, true) } ?: Mode.IDLE)
  }

  @ReactProp(name = "groupId")
  override fun setGroupId(view: FaceEdgeView, value: String?) =
    view.update { copy(groupId = value?.ifEmpty { null } ?: "default") }

  @ReactProp(name = "userId")
  override fun setUserId(view: FaceEdgeView, value: String?) = view.update { copy(userId = value?.ifEmpty { null }) }

  // An unrecognised value keeps the check on instead of silently disabling it.
  @ReactProp(name = "liveness")
  override fun setLiveness(view: FaceEdgeView, value: String?) = view.update {
    copy(liveness = LivenessMode.entries.find { it.name.equals(value, true) } ?: LivenessMode.PASSIVE)
  }

  @ReactProp(name = "samples")
  override fun setSamples(view: FaceEdgeView, value: Int) = view.update { copy(samples = value.coerceIn(3, 10)) }

  @ReactProp(name = "allowDuplicate")
  override fun setAllowDuplicate(view: FaceEdgeView, value: Boolean) = view.update { copy(allowDuplicate = value) }

  @ReactProp(name = "cooldownMs")
  override fun setCooldownMs(view: FaceEdgeView, value: Int) = view.update { copy(cooldownMs = value.toLong()) }

  @ReactProp(name = "timeoutMs")
  override fun setTimeoutMs(view: FaceEdgeView, value: Int) = view.update { copy(timeoutMs = value.toLong()) }

  @ReactProp(name = "screenFlash")
  override fun setScreenFlash(view: FaceEdgeView, value: Boolean) = view.update { copy(screenFlash = value) }

  @ReactProp(name = "facing")
  override fun setFacing(view: FaceEdgeView, value: String?) {
    view.front = value != "back"
  }

  @ReactProp(name = "resetKey")
  override fun setResetKey(view: FaceEdgeView, value: Int) {
    view.resetKey = value
  }

  private inline fun FaceEdgeView.update(change: com.faceedge.pipeline.SessionConfig.() -> com.faceedge.pipeline.SessionConfig) {
    pending = pending.change()
  }

  companion object {
    const val NAME = "FaceEdgeView"
  }
}
