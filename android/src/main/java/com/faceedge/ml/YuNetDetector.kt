package com.faceedge.ml

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * A detected face in image pixels. [landmarks] holds x,y pairs: right eye, left eye, nose tip,
 * right mouth corner, left mouth corner ("right" is the person's right).
 */
class Face(
  val x: Float, val y: Float, val width: Float, val height: Float,
  val score: Float, val landmarks: FloatArray,
) {
  val area get() = width * height

  fun iou(o: Face): Float {
    val iw = min(x + width, o.x + o.width) - max(x, o.x)
    val ih = min(y + height, o.y + o.height) - max(y, o.y)
    if (iw <= 0 || ih <= 0) return 0f
    val inter = iw * ih
    return inter / (area + o.area - inter)
  }
}

/** YuNet face detector. Post-processing follows OpenCV's FaceDetectorYN. */
class YuNetDetector(
  private val model: OrtModel,
  private val maxSide: Int = 320,
  private val scoreThreshold: Float = 0.7f,
  private val nmsThreshold: Float = 0.3f,
) : AutoCloseable {
  private var input = FloatArray(0)

  /** Faces sorted by size, largest first. */
  fun detect(image: RgbaImage): List<Face> {
    val scale = min(1f, maxSide.toFloat() / max(image.width, image.height))
    val w = max(1, (image.width * scale).roundToInt())
    val h = max(1, (image.height * scale).roundToInt())
    val padW = (w + 31) / 32 * 32
    val padH = (h + 31) / 32 * 32
    val size = padW * padH * 3
    if (input.size != size) input = FloatArray(size)
    val matrix = ImageOps.resizeMatrix(0f, 0f, image.width.toFloat(), image.height.toFloat(), w, h)
    ImageOps.sample(image, matrix, padW, padH, input, ChannelOrder.BGR, w, h)
    val out = model.run(input, size, longArrayOf(1, 3, padH.toLong(), padW.toLong()))
    return decode(out, padW, padH, image.width.toFloat() / w, image.height.toFloat() / h)
  }

  private fun decode(out: Map<String, FloatArray>, padW: Int, padH: Int, sx: Float, sy: Float): List<Face> {
    val candidates = ArrayList<Face>()
    for (stride in STRIDES) {
      val cols = padW / stride
      val rows = padH / stride
      val cls = out.getValue("cls_$stride")
      val obj = out.getValue("obj_$stride")
      val box = out.getValue("bbox_$stride")
      val kps = out.getValue("kps_$stride")
      for (r in 0 until rows) for (c in 0 until cols) {
        val i = r * cols + c
        val score = sqrt(cls[i].coerceIn(0f, 1f) * obj[i].coerceIn(0f, 1f))
        if (score < scoreThreshold) continue
        val w = exp(box[i * 4 + 2]) * stride
        val h = exp(box[i * 4 + 3]) * stride
        val x = (c + box[i * 4]) * stride - w / 2
        val y = (r + box[i * 4 + 1]) * stride - h / 2
        val points = FloatArray(10) { n ->
          if (n % 2 == 0) (kps[i * 10 + n] + c) * stride * sx else (kps[i * 10 + n] + r) * stride * sy
        }
        candidates.add(Face(x * sx, y * sy, w * sx, h * sy, score, points))
      }
    }
    candidates.sortByDescending { it.score }
    val kept = ArrayList<Face>()
    for (f in candidates) if (kept.none { it.iou(f) > nmsThreshold }) kept.add(f)
    kept.sortByDescending { it.area }
    return kept
  }

  override fun close() = model.close()

  private companion object {
    val STRIDES = intArrayOf(8, 16, 32)
  }
}
