package com.faceedge.pipeline

import com.faceedge.ml.Face
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/** Why a frame was accepted or skipped. [code] is what JavaScript receives. */
enum class Quality(val code: String) {
  OK("ok"),
  NO_FACE("no-face"),
  MULTIPLE_FACES("multiple-faces"),
  MOVE_CLOSER("move-closer"),
  MOVE_BACK("move-back"),
  CENTER_FACE("center-face"),
  LOOK_STRAIGHT("look-straight"),
  MORE_LIGHT("more-light"),
  LESS_LIGHT("less-light"),
  HOLD_STILL("hold-still"),
}

data class QualityConfig(
  /** Smallest face width in pixels. Below this, recognition loses detail. */
  val minFacePx: Float = 80f,
  val maxFaceRatio: Float = 0.9f,
  /**
   * With liveness on, the image must be at least this many times larger than the face. The context
   * models judge a face by its surroundings; at 2.1x they rejected a real person in most frames.
   */
  val minBackground: Float = 2.5f,
  val maxYaw: Float = 0.30f,
  val maxRollDegrees: Float = 25f,
  val minPitch: Float = 0.25f,
  val maxPitch: Float = 0.85f,
  val minBrightness: Float = 45f,
  val maxBrightness: Float = 225f,
  val minSharpness: Float = 25f,
)

class QualityGate(private val config: QualityConfig = QualityConfig()) {

  /** Cheap checks that only need the detection result. */
  fun checkFace(faces: List<Face>, imageW: Int, imageH: Int, onlyOnePerson: Boolean): Quality {
    val f = faces.firstOrNull() ?: return Quality.NO_FACE
    // People far behind are ignored; a second face of similar size is not.
    if (faces.size > 1 && faces[1].area > f.area * (if (onlyOnePerson) 0.25f else 0.7f)) return Quality.MULTIPLE_FACES
    if (f.width < config.minFacePx) return Quality.MOVE_CLOSER
    if (f.width > imageW * config.maxFaceRatio || f.height > imageH * config.maxFaceRatio) return Quality.MOVE_BACK
    for (i in 0 until 5) {
      val x = f.landmarks[i * 2]
      val y = f.landmarks[i * 2 + 1]
      if (x < 0 || y < 0 || x >= imageW || y >= imageH) return Quality.CENTER_FACE
    }
    if (f.y + f.height * 0.1f < 0 || f.y + f.height * 0.95f > imageH) return Quality.CENTER_FACE
    val p = pose(f)
    if (abs(p.yaw) > config.maxYaw || abs(p.rollDegrees) > config.maxRollDegrees ||
      p.pitch !in config.minPitch..config.maxPitch
    ) return Quality.LOOK_STRAIGHT
    return Quality.OK
  }

  /** Whether enough background is visible for a trustworthy liveness score. */
  fun checkFraming(f: Face, imageW: Int, imageH: Int): Quality {
    val available = minOf((imageW - 1) / f.width, (imageH - 1) / f.height)
    return if (available < config.minBackground) Quality.MOVE_BACK else Quality.OK
  }

  /** Lighting and blur, measured on the aligned face so results do not depend on distance. */
  fun checkPixels(aligned: FloatArray, size: Int): Quality {
    val plane = size * size
    val from = size / 5
    val to = size - from
    fun luma(i: Int) = (aligned[i] + 2 * aligned[plane + i] + aligned[2 * plane + i]) / 4
    var sum = 0.0; var lap = 0.0; var lap2 = 0.0; var n = 0
    for (y in from until to) for (x in from until to) {
      val i = y * size + x
      val c = luma(i)
      val l = luma(i - 1) + luma(i + 1) + luma(i - size) + luma(i + size) - 4 * c
      sum += c; lap += l; lap2 += l * l; n++
    }
    val brightness = sum / n
    if (brightness < config.minBrightness) return Quality.MORE_LIGHT
    if (brightness > config.maxBrightness) return Quality.LESS_LIGHT
    val mean = lap / n
    return if (lap2 / n - mean * mean < config.minSharpness) Quality.HOLD_STILL else Quality.OK
  }
}

/** [yaw] is positive when people turn towards their own left; [pitch] is about 0.5 when level. */
class Pose(val yaw: Float, val pitch: Float, val rollDegrees: Float)

fun pose(face: Face): Pose {
  val l = face.landmarks
  val ex = l[2] - l[0]
  val ey = l[3] - l[1]
  val eyeDistance = hypot(ex, ey).coerceAtLeast(1f)
  val ux = ex / eyeDistance
  val uy = ey / eyeDistance
  val mx = (l[0] + l[2]) / 2
  val my = (l[1] + l[3]) / 2
  val nx = l[4] - mx
  val ny = l[5] - my
  val mouthDown = -((l[6] + l[8]) / 2 - mx) * uy + ((l[7] + l[9]) / 2 - my) * ux
  val noseDown = -nx * uy + ny * ux
  return Pose(
    yaw = (nx * ux + ny * uy) / eyeDistance,
    pitch = if (mouthDown > 1f) noseDown / mouthDown else 0f,
    rollDegrees = Math.toDegrees(atan2(ey, ex).toDouble()).toFloat(),
  )
}
