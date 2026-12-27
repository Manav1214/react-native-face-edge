package com.faceedge

import android.net.Uri
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.module.annotations.ReactModule
import com.faceedge.ml.ChannelOrder
import com.faceedge.ml.EmbeddingModelSpec
import com.faceedge.ml.SFaceEmbedder
import com.faceedge.pipeline.MatchConfig
import com.faceedge.store.KeyLostException
import com.faceedge.store.TemplateExport
import com.faceedge.store.TemplateStore
import java.io.File
import java.io.IOException

@ReactModule(name = FaceEdgeModule.NAME)
class FaceEdgeModule(private val context: ReactApplicationContext) : NativeFaceEdgeSpec(context) {

  override fun getName() = NAME

  override fun initialize(options: ReadableMap, promise: Promise) = run(promise) {
    val parsed = parse(options)
    Engine.replace { Engine(context.applicationContext, parsed) }
    val e = engine()
    Arguments.createMap().apply {
      putInt("enrolled", e.index.size())
      putInt("needReenroll", e.stale)
      putString("modelId", parsed.spec.id)
    }
  }

  private fun parse(o: ReadableMap): EngineOptions {
    fun ReadableMap.number(key: String, fallback: Float) =
      if (hasKey(key) && !isNull(key)) getDouble(key).toFloat() else fallback

    val defaults = MatchConfig()
    val thresholds = if (o.hasKey("thresholds")) o.getMap("thresholds") else null
    val match = if (thresholds == null) defaults else MatchConfig(
      identifyThreshold = thresholds.number("identify", defaults.identifyThreshold),
      margin = thresholds.number("margin", defaults.margin),
      verifyThreshold = thresholds.number("verify", defaults.verifyThreshold),
    )
    require(match.identifyThreshold in 0f..1f && match.verifyThreshold in 0f..1f && match.margin in 0f..1f) {
      "Thresholds must be between 0 and 1"
    }
    val interval = when (if (o.hasKey("performanceMode")) o.getString("performanceMode") else null) {
      "fast" -> 0L
      "low-power" -> 200L
      else -> 80L
    }
    val custom = if (o.hasKey("customModel")) o.getMap("customModel") else null
    if (custom == null) return EngineOptions(interval, match, SFaceEmbedder.SFACE, null)
    require(thresholds != null) { "A custom model needs its own thresholds" }
    val id = requireNotNull(custom.getString("id")?.ifBlank { null }) { "customModel.id is required" }
    require(id != SFaceEmbedder.SFACE.id) { "customModel.id is reserved" }
    val spec = EmbeddingModelSpec(
      id = id,
      inputSize = custom.number("inputSize", 112f).toInt(),
      order = if (custom.hasKey("channelOrder") && custom.getString("channelOrder") == "bgr") ChannelOrder.BGR else ChannelOrder.RGB,
      mean = custom.number("mean", 0f),
      std = custom.number("std", 1f),
    )
    require(spec.inputSize in 32..512 && spec.std != 0f) { "Invalid customModel settings" }
    return EngineOptions(interval, match, spec, read(requireNotNull(custom.getString("path")) { "customModel.path is required" }))
  }

  override fun release(promise: Promise) = run(promise) { Engine.replace(null); null }

  override fun isEnrolled(userId: String, groupId: String, promise: Promise) =
    run(promise) { engine().index.contains(groupId, userId) }

  override fun listUsers(groupId: String?, promise: Promise) = run(promise) {
    val e = engine()
    Arguments.createArray().apply {
      for ((user, group, created) in e.store.list(groupId, e.options.spec.id)) pushMap(Arguments.createMap().apply {
        putString("userId", user)
        putString("groupId", group)
        putDouble("enrolledAt", created.toDouble())
      })
    }
  }

  override fun deleteUser(userId: String, groupId: String, promise: Promise) = run(promise) {
    val e = engine()
    val deleted = e.store.delete(groupId, userId)
    e.index.remove(groupId, userId)
    deleted
  }

  /** Also works before initialize(), so an app can recover when the encryption key is lost. */
  override fun clearAll(promise: Promise) = run(promise) {
    val e = Engine.current
    if (e != null) {
      e.store.clear()
      e.index.clear()
    } else TemplateStore(context.applicationContext).use { it.clear() }
    null
  }

  override fun exportTemplates(passphrase: String, promise: Promise) = run(promise) {
    val bytes = TemplateExport.seal(engine().store.loadAll(), passphrase)
    val dir = File(context.cacheDir, "faceedge-export").apply { mkdirs() }
    File(dir, "faces-${System.currentTimeMillis()}.fedge").apply { writeBytes(bytes) }.absolutePath
  }

  override fun importTemplates(path: String, passphrase: String, promise: Promise) = run(promise) {
    val items = TemplateExport.open(read(path), passphrase)
    engine().import(items)
    items.size
  }

  override fun getDiagnostics(promise: Promise) = run(promise) {
    val e = engine()
    Arguments.createMap().apply {
      putInt("enrolled", e.index.size())
      putString("modelId", e.options.spec.id)
      putInt("frames", e.diagnostics.frameCount())
      putMap("averageMs", Arguments.createMap().apply { e.diagnostics.averageMs().forEach { (k, v) -> putDouble(k, v) } })
      putArray("recentFlashes", Arguments.createArray().apply {
        for (f in e.diagnostics.recentFlashes()) pushMap(Arguments.createMap().apply {
          putBoolean("passed", f.passed)
          putDouble("correlation", f.correlation.toDouble())
          putDouble("gain", f.gain.toDouble())
          putDouble("similarity", f.similarity.toDouble())
        })
      })
      putMap("quality", Arguments.createMap().apply { e.diagnostics.qualityCounts().forEach { (k, v) -> putInt(k, v) } })
    }
  }

  private fun engine() = Engine.current ?: throw IllegalStateException("Call FaceEdge.initialize() first")

  private fun read(path: String): ByteArray {
    val uri = Uri.parse(path)
    return when (uri.scheme) {
      "content" -> context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException("Cannot open file")
      "file" -> File(requireNotNull(uri.path)).readBytes()
      else -> File(path).readBytes()
    }
  }

  private fun run(promise: Promise, block: () -> Any?) {
    Engine.executor.execute {
      try {
        promise.resolve(block())
      } catch (e: KeyLostException) {
        promise.reject("storage-key-lost", e.message, e)
      } catch (e: IllegalArgumentException) {
        promise.reject("invalid-argument", e.message, e)
      } catch (e: IllegalStateException) {
        promise.reject("not-initialized", e.message, e)
      } catch (e: IOException) {
        promise.reject("io-error", e.message, e)
      } catch (e: Exception) {
        promise.reject("internal-error", e.message ?: e.javaClass.simpleName, e)
      }
    }
  }

  companion object {
    const val NAME = "FaceEdge"
  }
}
