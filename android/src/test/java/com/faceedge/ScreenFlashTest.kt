package com.faceedge

import com.faceedge.pipeline.ScreenFlash
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class ScreenFlashTest {
  /** [reflect] is how strongly the shown colour adds to the scene, relative to the face's own colour. */
  private fun play(
    seed: Int, reflect: Float, same: Float = 0.7f,
    shown: (ScreenFlash, Int) -> ScreenFlash.Color = { f, _ -> f.color!! },
  ): ScreenFlash {
    val r = Random(seed)
    val f = ScreenFlash(0, r)
    val ambient = floatArrayOf(.35f, .22f, .15f)
    var now = 0L
    var i = 0
    while (f.state == ScreenFlash.State.RUNNING && !f.expire(now)) {
      now += 100
      if (!f.ready(now)) continue
      val light = shown(f, i++ / 2).rgb
      f.add(FloatArray(3) { ambient[it] * (1 + reflect * light[it] + 0.004f * (r.nextFloat() * 2 - 1)) }, same, now)
    }
    return f
  }

  @Test fun sequenceUsesEveryColourWithoutRepeats() = repeat(200) {
    val s = ScreenFlash(0, Random(it)).sequence
    assertEquals(3, s.toSet().size)
    assertTrue(s.zipWithNext().all { (a, b) -> a != b })
  }

  @Test fun skinPasses() = repeat(50) { assertEquals(ScreenFlash.State.PASSED, play(it, .12f).state) }

  @Test fun screenWithoutReflectionFails() = repeat(50) { assertEquals(ScreenFlash.State.FAILED, play(it, .005f).state) }

  /** A video of an earlier session carries that session's colours. It may only pass on the same order. */
  @Test fun replayedReflectionOfAnotherSequenceFails() {
    val passed = (0 until 300).count { seed ->
      val old = ScreenFlash(0, Random(seed + 10_000)).sequence
      val f = play(seed, .12f) { _, step -> old[step] }
      if (f.state == ScreenFlash.State.PASSED) assertEquals(old, f.sequence)
      f.state == ScreenFlash.State.PASSED
    }
    println("replayed sessions passed: $passed of 300")
    assertTrue("$passed", passed < 45)
  }

  @Test fun swappingThePersonFails() = assertEquals(ScreenFlash.State.FAILED, play(1, .12f, same = .1f).state)

  @Test fun missingFramesTimeOut() {
    val f = ScreenFlash(0)
    assertFalse(f.expire(4000))
    assertTrue(f.expire(5001))
  }
}
