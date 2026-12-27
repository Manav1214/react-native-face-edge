package com.faceedge

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.camera.view.PreviewView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.faceedge.camera.FrameSource
import com.faceedge.ml.RgbaImage
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/**
 * Saves the exact frames the pipeline would see, for offline liveness evaluation.
 * adb shell am start -n com.faceedge.test/com.faceedge.CaptureActivity --es label real --ei seconds 40
 */
class CaptureActivity : Activity(), LifecycleOwner {
  private val registry = LifecycleRegistry(this)
  override val lifecycle: Lifecycle get() = registry
  private val executor = Executors.newSingleThreadExecutor()
  private lateinit var source: FrameSource
  private lateinit var text: TextView
  private var saved = 0

  override fun onCreate(state: Bundle?) {
    super.onCreate(state)
    registry.currentState = Lifecycle.State.CREATED
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    val label = (intent.getStringExtra("label") ?: "frames").filter { it.isLetterOrDigit() || it == '_' }
    val seconds = intent.getIntExtra("seconds", 40)
    val dir = File(filesDir, "capture/$label").apply { deleteRecursively(); mkdirs() }
    val preview = PreviewView(this).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
    text = TextView(this).apply { textSize = 22f; setTextColor(Color.YELLOW); gravity = Gravity.CENTER_HORIZONTAL; setPadding(20, 60, 20, 0) }
    setContentView(FrameLayout(this).apply { addView(preview); addView(text) })
    source = FrameSource(
      this, preview, executor, { 250L },
      onFrame = { image, _ -> save(image, dir, label) },
      onError = { code, message -> runOnUiThread { text.text = "$code: $message" } },
    )
    source.start(this, true)
    preview.postDelayed({ finish() }, seconds * 1000L)
  }

  private fun save(image: RgbaImage, dir: File, label: String) {
    val stamp = System.currentTimeMillis()
    val bitmap = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
    bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(image.data, 0, image.width * image.height * 4))
    File(dir, "$stamp.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    bitmap.recycle()
    saved++
    runOnUiThread { text.text = "Recording \"$label\": $saved" }
  }

  override fun onStart() { super.onStart(); registry.currentState = Lifecycle.State.STARTED }
  override fun onResume() { super.onResume(); registry.currentState = Lifecycle.State.RESUMED }
  override fun onPause() { registry.currentState = Lifecycle.State.STARTED; super.onPause() }
  override fun onStop() { registry.currentState = Lifecycle.State.CREATED; super.onStop() }
  override fun onDestroy() {
    source.stop()
    registry.currentState = Lifecycle.State.DESTROYED
    executor.shutdown()
    super.onDestroy()
  }
}
