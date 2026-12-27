package com.faceedge.ml

/** Upright, tightly packed RGBA image. [data] may be reused between frames. */
class RgbaImage(val width: Int, val height: Int, val data: ByteArray) {
  init {
    require(width > 0 && height > 0 && data.size >= width * height * 4) { "Invalid image" }
  }
}

enum class ChannelOrder { RGB, BGR }

internal object ImageOps {
  /**
   * Samples [src] through the affine map (dst -> src) x' = a*x + b*y + c, y' = d*x + e*y + f into
   * a planar float tensor. Pixels outside the image are 0, or mirrored with [reflect]. Only [fillW] x [fillH] pixels of the
   * [dstW] x [dstH] output are sampled; the rest is padding.
   */
  fun sample(
    src: RgbaImage, m: FloatArray, dstW: Int, dstH: Int, out: FloatArray, order: ChannelOrder,
    fillW: Int = dstW, fillH: Int = dstH, reflect: Boolean = false,
  ) {
    val plane = dstW * dstH
    require(out.size >= plane * 3)
    if (fillW < dstW || fillH < dstH) out.fill(0f)
    val first = if (order == ChannelOrder.RGB) 0 else 2
    val w = src.width
    val h = src.height
    val d = src.data
    for (y in 0 until fillH) {
      for (x in 0 until fillW) {
        val sx = m[0] * x + m[1] * y + m[2]
        val sy = m[3] * x + m[4] * y + m[5]
        val x0 = kotlin.math.floor(sx).toInt()
        val y0 = kotlin.math.floor(sy).toInt()
        val fx = sx - x0
        val fy = sy - y0
        val i = y * dstW + x
        for (ch in 0..2) {
          val c = if (ch == 1) 1 else if (ch == 0) first else 2 - first
          val v = if (x0 >= 0 && y0 >= 0 && x0 < w - 1 && y0 < h - 1) {
            val p = (y0 * w + x0) * 4 + c
            val q = p + w * 4
            val top = (d[p].toInt() and 255) * (1 - fx) + (d[p + 4].toInt() and 255) * fx
            val bottom = (d[q].toInt() and 255) * (1 - fx) + (d[q + 4].toInt() and 255) * fx
            top * (1 - fy) + bottom * fy
          } else {
            val ax = if (reflect) mirror(x0, w) else x0
            val bx = if (reflect) mirror(x0 + 1, w) else x0 + 1
            val ay = if (reflect) mirror(y0, h) else y0
            val by = if (reflect) mirror(y0 + 1, h) else y0 + 1
            border(d, w, h, ax, ay, c) * (1 - fx) * (1 - fy) +
              border(d, w, h, bx, ay, c) * fx * (1 - fy) +
              border(d, w, h, ax, by, c) * (1 - fx) * fy +
              border(d, w, h, bx, by, c) * fx * fy
          }
          out[ch * plane + i] = v
        }
      }
    }
  }

  private fun mirror(i: Int, n: Int): Int {
    if (n == 1) return 0
    val period = 2 * (n - 1)
    val m = ((i % period) + period) % period
    return if (m < n) m else period - m
  }

  private fun border(d: ByteArray, w: Int, h: Int, x: Int, y: Int, c: Int): Float =
    if (x < 0 || y < 0 || x >= w || y >= h) 0f else (d[(y * w + x) * 4 + c].toInt() and 255).toFloat()

  /** Maps destination pixel centres onto a source rectangle, matching OpenCV's bilinear resize. */
  fun resizeMatrix(x0: Float, y0: Float, srcW: Float, srcH: Float, dstW: Int, dstH: Int): FloatArray {
    val sx = srcW / dstW
    val sy = srcH / dstH
    return floatArrayOf(sx, 0f, x0 + sx / 2 - 0.5f, 0f, sy, y0 + sy / 2 - 0.5f)
  }
}
