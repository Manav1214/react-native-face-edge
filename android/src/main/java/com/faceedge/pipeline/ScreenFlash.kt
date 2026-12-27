package com.faceedge.pipeline

import com.faceedge.ml.ChannelOrder
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Shows random colours on the phone's screen and checks that the face reflects them in that order.
 * Skin reflects the light. A photo or video on another screen mostly shows its own light instead.
 *
 * Fails closed: strong sunlight hides the reflection, and then nobody passes. A sheet of paper also
 * reflects light, so prints are left to the passive models.
 */
class ScreenFlash(
  private val startedAt: Long,
  random: Random = Random.Default,
  private val config: Config = Config(),
) {
  class Config(
    /** Screen, camera and frame queue all lag, so ignore frames this soon after a colour change. */
    val settleMs: Long = 250,
    val samplesPerStep: Int = 2,
    val timeoutMs: Long = 5000,
    /** How well reflected colours must follow the shown colours, -1 to 1. */
    val minCorrelation: Float = 0.80f,
    /** Smallest reflected colour change, relative to the face's own brightness. */
    val minGain: Float = 0.03f,
    /** The face must stay the same person. Lower than normal matching, because colours tint it. */
    val minSimilarity: Float = 0.35f,
  )

  enum class Color(val argb: Int, val rgb: FloatArray) {
    RED(0xFFFF0000.toInt(), floatArrayOf(1f, 0f, 0f)),
    GREEN(0xFF00FF00.toInt(), floatArrayOf(0f, 1f, 0f)),
    BLUE(0xFF0000FF.toInt(), floatArrayOf(0f, 0f, 1f)),
  }

  enum class State { RUNNING, PASSED, FAILED }

  /** Four colours: every colour at least once and never the same twice in a row. */
  internal val sequence: List<Color> = Color.entries.shuffled(random).let { it + it.take(2).random(random) }

  private val observed = Array(sequence.size) { FloatArray(3) }
  private var step = 0
  private var stepAt = startedAt
  private var samples = 0
  var correlation = 0f
    private set
  var gain = 0f
    private set
  var similarity = 1f
    private set
  var state = State.RUNNING
    private set

  val color: Color? get() = if (state == State.RUNNING) sequence[step] else null

  /** True when this frame clearly belongs to the current colour. */
  fun ready(nowMs: Long) = state == State.RUNNING && nowMs - stepAt >= config.settleMs

  fun expire(nowMs: Long): Boolean {
    if (state == State.RUNNING && nowMs - startedAt > config.timeoutMs) state = State.FAILED
    return state == State.FAILED
  }

  /** [skin] is the average linear RGB of the face; [samePerson] its similarity to the first face. */
  fun add(skin: FloatArray, samePerson: Float, nowMs: Long): State {
    if (!ready(nowMs)) return state
    similarity = minOf(similarity, samePerson)
    for (c in 0..2) observed[step][c] += skin[c] / config.samplesPerStep
    if (++samples < config.samplesPerStep) return state
    samples = 0
    stepAt = nowMs
    if (++step == sequence.size) judge()
    return state
  }

  private fun judge() {
    val seen = centre(Array(sequence.size) { k ->
      FloatArray(3) { c -> observed[k][c] / (observed.map { it[c] }.average().toFloat().coerceAtLeast(1e-4f)) }
    })
    val shown = centre(Array(sequence.size) { sequence[it].rgb.copyOf() })
    var dot = 0f; var ss = 0f; var oo = 0f
    for (k in seen.indices) for (c in 0..2) {
      dot += seen[k][c] * shown[k][c]
      ss += shown[k][c] * shown[k][c]
      oo += seen[k][c] * seen[k][c]
    }
    gain = dot / ss
    correlation = if (oo > 0f) dot / sqrt(oo * ss) else 0f
    val ok = correlation >= config.minCorrelation && gain >= config.minGain && similarity >= config.minSimilarity
    state = if (ok) State.PASSED else State.FAILED
  }

  /** Removes each channel's average and each step's brightness, leaving only colour changes. */
  private fun centre(m: Array<FloatArray>): Array<FloatArray> {
    for (c in 0..2) {
      val mean = m.map { it[c] }.average().toFloat()
      for (row in m) row[c] -= mean
    }
    for (row in m) {
      val mean = row.average().toFloat()
      for (c in 0..2) row[c] -= mean
    }
    return m
  }

  companion object {
    private val LINEAR = FloatArray(256) { (it / 255f).pow(2.2f) }

    /** Average linear RGB of the cheeks and nose, below the eyes so glasses do not matter. */
    fun skin(aligned: FloatArray, size: Int, order: ChannelOrder): FloatArray {
      val out = FloatArray(3)
      val plane = size * size
      var n = 0
      for (y in size * 60 / 112 until size * 84 / 112) for (x in size * 32 / 112 until size * 80 / 112) {
        for (c in 0..2) {
          val ch = if (order == ChannelOrder.RGB) c else 2 - c
          out[c] += LINEAR[aligned[ch * plane + y * size + x].toInt().coerceIn(0, 255)]
        }
        n++
      }
      for (c in 0..2) out[c] /= n
      return out
    }
  }
}
