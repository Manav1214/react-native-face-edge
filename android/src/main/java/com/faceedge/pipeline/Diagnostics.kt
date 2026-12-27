package com.faceedge.pipeline

enum class Stage(val code: String) { DETECT("detect"), ALIGN("align"), LIVENESS("liveness"), EMBED("embed"), MATCH("match") }

/** Average time per stage and the reasons frames were skipped. */
class Diagnostics {
  private val totals = LongArray(Stage.entries.size)
  private val counts = IntArray(Stage.entries.size)
  private val quality = IntArray(Quality.entries.size)
  private var frames = 0

  /** Newest last. */
  private val flashes = ArrayDeque<FlashRecord>()

  class FlashRecord(val passed: Boolean, val correlation: Float, val gain: Float, val similarity: Float)

  @Synchronized fun flash(f: ScreenFlash) {
    flashes.addLast(FlashRecord(f.state == ScreenFlash.State.PASSED, f.correlation, f.gain, f.similarity))
    if (flashes.size > 20) flashes.removeFirst()
  }

  @Synchronized fun recentFlashes() = flashes.toList()

  inline fun <T> time(stage: Stage, block: () -> T): T {
    val start = System.nanoTime()
    try {
      return block()
    } finally {
      record(stage, System.nanoTime() - start)
    }
  }

  @Synchronized fun record(stage: Stage, nanos: Long) {
    totals[stage.ordinal] += nanos
    counts[stage.ordinal]++
  }

  @Synchronized fun frame(q: Quality) {
    frames++
    quality[q.ordinal]++
  }

  @Synchronized fun averageMs(): Map<String, Double> =
    Stage.entries.associate { it.code to if (counts[it.ordinal] == 0) 0.0 else totals[it.ordinal] / 1e6 / counts[it.ordinal] }

  @Synchronized fun qualityCounts(): Map<String, Int> = Quality.entries.associate { it.code to quality[it.ordinal] }

  @Synchronized fun frameCount() = frames

  @Synchronized fun reset() {
    totals.fill(0); counts.fill(0); quality.fill(0); frames = 0; flashes.clear()
  }
}
