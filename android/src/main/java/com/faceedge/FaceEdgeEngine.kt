package com.faceedge

import android.content.Context
import com.faceedge.ml.EmbeddingModelSpec
import com.faceedge.pipeline.Diagnostics
import com.faceedge.pipeline.FaceModels
import com.faceedge.pipeline.MatchConfig
import com.faceedge.store.StoredTemplate
import com.faceedge.store.Template
import com.faceedge.store.TemplateIndex
import com.faceedge.store.TemplateStore
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class EngineOptions(
  val frameIntervalMs: Long,
  val match: MatchConfig,
  val spec: EmbeddingModelSpec,
  val customModel: ByteArray?,
)

/** Everything that is loaded once and shared by the module and the camera view. */
class Engine(context: Context, val options: EngineOptions) : AutoCloseable {
  val index = TemplateIndex()
  val diagnostics = Diagnostics()
  val store = TemplateStore(context)
  val models: FaceModels
  /** People enrolled with a different recognition model. They must be enrolled again. */
  var stale = 0
    private set

  init {
    try {
      for (t in store.loadAll()) addToIndex(t)
      // One thread: on a Snapdragon 778G this was faster than 2 or 4 (95 vs 132 and 126 ms per frame).
      models = FaceModels(
        { name -> context.assets.open("faceedge/$name").use { it.readBytes() } }, 1, options.spec, options.customModel
      )
    } catch (e: Throwable) {
      store.close()
      throw e
    }
  }

  private fun addToIndex(t: StoredTemplate) {
    if (t.modelId == options.spec.id) index.put(t.groupId, t.userId, t.template) else stale++
  }

  fun save(groupId: String, userId: String, template: Template) =
    import(listOf(StoredTemplate(groupId, userId, options.spec.id, System.currentTimeMillis(), template)))

  fun import(items: List<StoredTemplate>) {
    store.save(items)
    items.forEach(::addToIndex)
  }

  override fun close() {
    models.close()
    store.close()
  }

  companion object {
    /**
     * The single thread that owns the models: loading, frames and closing all run here, so a model
     * can never be closed while a frame is using it.
     */
    val executor: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "FaceEdge").apply { priority = 7 } }

    @Volatile var current: Engine? = null
      private set

    /** Call on [executor]. */
    fun replace(create: (() -> Engine)?) {
      current?.close()
      current = null
      current = create?.invoke()
    }
  }
}
