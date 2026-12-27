package com.faceedge.pipeline

/** Collects several good samples of one person from a live stream. Bad frames never reset it. */
class EnrollSession(
  val required: Int = 5,
  private val minIntervalMs: Long = 200,
  /** Samples of one person must resemble each other at least this much. */
  private val consistency: Float = 0.45f,
  /** Near-identical frames add nothing, so wait up to [maxWaitMs] for a more varied one. */
  private val tooSimilar: Float = 0.97f,
  private val maxWaitMs: Long = 700,
) {
  enum class Outcome { ACCEPTED, SKIPPED, RESTARTED, COMPLETE }

  private val collected = ArrayList<FloatArray>()
  private var lastAccepted = Long.MIN_VALUE / 2
  private var mismatches = 0

  val samples: List<FloatArray> get() = collected
  val isComplete get() = collected.size >= required

  init {
    require(required in 1..20) { "samples must be between 1 and 20" }
  }

  fun add(embedding: FloatArray, nowMs: Long): Outcome {
    if (isComplete) return Outcome.COMPLETE
    if (nowMs - lastAccepted < minIntervalMs) return Outcome.SKIPPED
    if (collected.isNotEmpty()) {
      val similarity = collected.map { dot(it, embedding) }
      if (similarity.average() < consistency) {
        // One odd frame is noise. Several in a row means the first samples were bad or the person
        // changed, and mixing two people in one template must never happen.
        if (++mismatches < 4) return Outcome.SKIPPED
        reset()
        return Outcome.RESTARTED
      }
      if (similarity.max() > tooSimilar && nowMs - lastAccepted < maxWaitMs) return Outcome.SKIPPED
    }
    mismatches = 0
    collected.add(embedding)
    lastAccepted = nowMs
    return if (isComplete) Outcome.COMPLETE else Outcome.ACCEPTED
  }

  fun reset() {
    collected.clear()
    mismatches = 0
    lastAccepted = Long.MIN_VALUE / 2
  }
}

internal fun dot(a: FloatArray, b: FloatArray): Float {
  var s = 0f
  for (i in a.indices) s += a[i] * b[i]
  return s
}
