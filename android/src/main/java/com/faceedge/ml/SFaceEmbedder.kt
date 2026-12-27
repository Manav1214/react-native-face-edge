package com.faceedge.ml

import kotlin.math.sqrt

/** Describes a recognition model. [id] is stored with every template. */
data class EmbeddingModelSpec(
  val id: String,
  val inputSize: Int = 112,
  val order: ChannelOrder = ChannelOrder.RGB,
  val mean: Float = 0f,
  val std: Float = 1f,
)

/** Turns an aligned face into a unit-length embedding. */
class SFaceEmbedder(private val model: OrtModel, val spec: EmbeddingModelSpec) : AutoCloseable {
  private val size = spec.inputSize * spec.inputSize * 3
  private val input = FloatArray(size)

  /** [aligned] is a planar 0-255 tensor of the model's input size, in the model's channel order. */
  fun embed(aligned: FloatArray): FloatArray {
    for (i in 0 until size) input[i] = (aligned[i] - spec.mean) / spec.std
    val side = spec.inputSize.toLong()
    val v = model.run(input, size, longArrayOf(1, 3, side, side)).values.first()
    var sum = 0.0
    for (f in v) sum += f * f
    val norm = sqrt(sum).toFloat()
    check(norm > 0f && norm.isFinite()) { "Recognition model returned an invalid embedding" }
    for (i in v.indices) v[i] /= norm
    return v
  }

  override fun close() = model.close()

  companion object {
    val SFACE = EmbeddingModelSpec("sface-2021dec-w8")
  }
}
