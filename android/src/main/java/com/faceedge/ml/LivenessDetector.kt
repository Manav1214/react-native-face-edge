package com.faceedge.ml

import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** Probability (0-1) that the face is live, from two independently trained model families. */
class LivenessScore(val context: Float, val texture: Float) {
  /** A face is only as live as the most suspicious model says. */
  val value get() = min(context, texture)
}

/**
 * Passive print and screen detection.
 * - context: two MiniFASNet models that see the face with 2.7x and 4x surroundings.
 * - texture: a model trained on 1.5x crops that looks at skin, print and screen texture.
 */
class LivenessDetector(
  private val near: OrtModel, private val wide: OrtModel, private val texture: OrtModel,
) : AutoCloseable {
  private val input = FloatArray(SIDE * SIDE * 3)
  private val textureInput = FloatArray(TEXTURE_SIDE * TEXTURE_SIDE * 3)
  private var large = FloatArray(0)

  fun score(image: RgbaImage, face: Face) = LivenessScore(
    context = (context(near, image, face, 2.7f) + context(wide, image, face, 4.0f)) / 2,
    texture = texture(image, face),
  )

  private fun context(model: OrtModel, image: RgbaImage, face: Face, wanted: Float): Float {
    val b = cropBox(image.width, image.height, face, wanted)
    val m = ImageOps.resizeMatrix(
      b[0].toFloat(), b[1].toFloat(), (b[2] - b[0] + 1).toFloat(), (b[3] - b[1] + 1).toFloat(), SIDE, SIDE
    )
    ImageOps.sample(image, m, SIDE, SIDE, input, ChannelOrder.BGR)
    return model.run(input, input.size, longArrayOf(1, 3, SIDE.toLong(), SIDE.toLong())).values.first()[1]
  }

  private fun texture(image: RgbaImage, face: Face): Float {
    val crop = (max(face.width, face.height) * 1.5f).toInt().coerceAtLeast(1)
    val x = (face.x + face.width / 2 - crop / 2f).toInt()
    val y = (face.y + face.height / 2 - crop / 2f).toInt()
    // Average whole blocks when shrinking: skipping pixels would hide or invent screen patterns.
    val k = ceil(crop / TEXTURE_SIDE.toFloat()).toInt().coerceIn(1, 6)
    val side = TEXTURE_SIDE * k
    if (large.size != side * side * 3) large = FloatArray(side * side * 3)
    val m = ImageOps.resizeMatrix(x.toFloat(), y.toFloat(), crop.toFloat(), crop.toFloat(), side, side)
    ImageOps.sample(image, m, side, side, large, ChannelOrder.RGB, reflect = true)
    val scale = 1f / (k * k * 255f)
    for (c in 0..2) for (ty in 0 until TEXTURE_SIDE) for (tx in 0 until TEXTURE_SIDE) {
      var sum = 0f
      for (dy in 0 until k) {
        val row = c * side * side + (ty * k + dy) * side + tx * k
        for (dx in 0 until k) sum += large[row + dx]
      }
      textureInput[(c * TEXTURE_SIDE + ty) * TEXTURE_SIDE + tx] = sum * scale
    }
    val s = TEXTURE_SIDE.toLong()
    val logits = model(textureInput, longArrayOf(1, 3, s, s))
    return 1f / (1f + exp(logits[1] - logits[0]))
  }

  private fun model(data: FloatArray, shape: LongArray) = texture.run(data, data.size, shape).values.first()

  /** Same crop as the reference project: enlarge the box, then shift it back inside the image. */
  private fun cropBox(w: Int, h: Int, f: Face, wanted: Float): IntArray {
    val scale = min((h - 1) / f.height, min((w - 1) / f.width, wanted))
    val nw = f.width * scale
    val nh = f.height * scale
    var l = f.x + f.width / 2 - nw / 2
    var t = f.y + f.height / 2 - nh / 2
    var r = l + nw
    var b = t + nh
    if (l < 0) { r -= l; l = 0f }
    if (t < 0) { b -= t; t = 0f }
    if (r > w - 1) { l -= r - w + 1; r = (w - 1).toFloat() }
    if (b > h - 1) { t -= b - h + 1; b = (h - 1).toFloat() }
    return intArrayOf(l.toInt().coerceAtLeast(0), t.toInt().coerceAtLeast(0), r.toInt(), b.toInt())
  }

  override fun close() {
    near.close()
    wide.close()
    texture.close()
  }

  private companion object {
    const val SIDE = 80
    const val TEXTURE_SIDE = 128
  }
}
