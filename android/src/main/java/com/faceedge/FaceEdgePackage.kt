package com.faceedge

import com.facebook.react.BaseReactPackage
import com.facebook.react.bridge.NativeModule
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.module.model.ReactModuleInfo
import com.facebook.react.module.model.ReactModuleInfoProvider
import com.facebook.react.uimanager.ViewManager

class FaceEdgePackage : BaseReactPackage() {
  override fun createViewManagers(reactContext: ReactApplicationContext): List<ViewManager<*, *>> =
    listOf(FaceEdgeViewManager())

  override fun getModule(name: String, reactContext: ReactApplicationContext): NativeModule? =
    if (name == FaceEdgeModule.NAME) FaceEdgeModule(reactContext) else null

  override fun getReactModuleInfoProvider() = ReactModuleInfoProvider {
    mapOf(
      FaceEdgeModule.NAME to ReactModuleInfo(
        FaceEdgeModule.NAME, FaceEdgeModule::class.java.name,
        /* canOverrideExistingModule */ false, /* needsEagerInit */ false,
        /* isCxxModule */ false, /* isTurboModule */ true,
      )
    )
  }
}
