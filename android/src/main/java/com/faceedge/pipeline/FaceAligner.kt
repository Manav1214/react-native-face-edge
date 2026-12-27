package com.faceedge.pipeline

import com.faceedge.ml.ChannelOrder
import com.faceedge.ml.Face
import com.faceedge.ml.ImageOps
import com.faceedge.ml.RgbaImage

/** Rotates, scales and shifts a face so the five landmarks land on the model's standard positions. */
class FaceAligner(private val size: Int, private val order: ChannelOrder) {
  /** Reused between calls. */
  val output = FloatArray(size * size * 3)

  fun align(image: RgbaImage, face: Face): FloatArray {
    ImageOps.sample(image, inverseTransform(face.landmarks), size, size, output, order)
    return output
  }

  /** Least-squares similarity transform, returned as the dst -> src matrix. */
  internal fun inverseTransform(src: FloatArray): FloatArray {
    val k = size / 112f
    var smx = 0f; var smy = 0f; var dmx = 0f; var dmy = 0f
    for (i in 0 until 5) {
      smx += src[i * 2] / 5; smy += src[i * 2 + 1] / 5
      dmx += TEMPLATE[i * 2] * k / 5; dmy += TEMPLATE[i * 2 + 1] * k / 5
    }
    var a = 0f; var b = 0f; var v = 0f
    for (i in 0 until 5) {
      val sx = src[i * 2] - smx; val sy = src[i * 2 + 1] - smy
      val dx = TEMPLATE[i * 2] * k - dmx; val dy = TEMPLATE[i * 2 + 1] * k - dmy
      a += sx * dx + sy * dy
      b += sx * dy - sy * dx
      v += sx * sx + sy * sy
    }
    a /= v; b /= v
    // Inverse of [a -b; b a] is [a b; -b a] / (a^2 + b^2)
    val det = a * a + b * b
    val ia = a / det; val ib = b / det
    return floatArrayOf(
      ia, ib, smx - (ia * dmx + ib * dmy),
      -ib, ia, smy - (-ib * dmx + ia * dmy),
    )
  }

  private companion object {
    val TEMPLATE = floatArrayOf(
      38.2946f, 51.6963f, 73.5318f, 51.5014f, 56.0252f, 71.7366f, 41.5493f, 92.3655f, 70.7299f, 92.2041f
    )
  }
}
