package com.faceedge.pipeline

import com.faceedge.ml.Face
import kotlin.math.abs
import kotlin.random.Random

enum class LivenessMode { OFF, PASSIVE, ACTIVE }

/**
 * Decides from per-frame scores of one tracked face. Scores are never averaged: a fake that looks
 * real in a few frames must not be able to hide its bad ones.
 *
 * Settings come from recordings at 4 frames per second. Rules therefore use time as well as frame
 * counts: ten near-identical frames in a second are not ten independent checks.
 */
class PassiveLiveness(
  /** A frame at or above this counts towards "live". Anything lower restarts the run. */
  private val pass: Float = 0.70f,
  /** A frame below this is a strike. */
  private val suspicious: Float = 0.20f,
  /** Passing frames needed in a row... */
  private val needed: Int = 4,
  /** ...covering at least this long. */
  private val minRunMs: Long = 700,
  /** Strikes, without a "live" in between, that are reported as spoof. */
  private val strikesForSpoof: Int = 6,
  /** Strikes closer together than this count once. */
  private val strikeIntervalMs: Long = 230,
) {
  enum class State { PENDING, LIVE, SPOOF }

  private var streak = 0
  private var runStart = 0L
  private var lastMs = 0L
  private var strikes = 0
  private var lastStrike = Long.MIN_VALUE / 2
  private var rejected = false

  /** True while an unbroken run of passing frames is in progress. */
  val running get() = streak > 0

  fun add(score: Float, nowMs: Long): State {
    lastMs = nowMs
    if (score >= pass) {
      if (streak++ == 0) runStart = nowMs
    } else {
      streak = 0
      if (score < suspicious && nowMs - lastStrike >= strikeIntervalMs) {
        strikes++
        lastStrike = nowMs
      }
    }
    // Proven live: forget old strikes. Otherwise a few odd frames spread over minutes add up to "spoof".
    if (state == State.LIVE) strikes = 0
    return state
  }

  val state: State
    get() {
      // A face that was rejected once has to be more convincing.
      val factor = if (rejected) 2 else 1
      return when {
        strikes >= strikesForSpoof -> State.SPOOF
        streak >= needed * factor && lastMs - runStart >= minRunMs * factor -> State.LIVE
        else -> State.PENDING
      }
    }

  /** A frame could not be judged: the run must start again, but it is not a strike. */
  fun interrupt() {
    streak = 0
  }

  /** After reporting a spoof: the same face may try again, under stricter rules. */
  fun retryAfterSpoof() {
    streak = 0
    strikes = 0
    rejected = true
  }

  /** A different face is in view. */
  fun reset() {
    streak = 0
    strikes = 0
    rejected = false
  }
}

/** Asks for a head turn in a random direction, then back to the front. */
class HeadTurnChallenge(private val random: Random = Random.Default, private val timeoutMs: Long = 8000) {
  enum class Step(val code: String) {
    TURN_LEFT("turn-left"), TURN_RIGHT("turn-right"), LOOK_STRAIGHT("look-straight"), PASSED("passed"), FAILED("failed")
  }

  private var left = random.nextBoolean()
  private var startedAt = -1L
  private var turned = false
  private var done: Step? = null
  private var wrongFrames = 0

  fun update(face: Face, nowMs: Long): Step {
    done?.let { return it }
    if (startedAt < 0) startedAt = nowMs
    if (nowMs - startedAt > timeoutMs) return Step.FAILED.also { done = it }
    val yaw = pose(face).yaw
    if (!turned) {
      if (yaw * (if (left) 1 else -1) > TURN) turned = true
      else if (yaw * (if (left) 1 else -1) < -TURN && ++wrongFrames >= 3) return Step.FAILED.also { done = it }
    } else if (abs(yaw) < FRONT) {
      return Step.PASSED.also { done = it }
    }
    return if (turned) Step.LOOK_STRAIGHT else if (left) Step.TURN_LEFT else Step.TURN_RIGHT
  }

  val passed get() = done == Step.PASSED

  fun reset() {
    left = random.nextBoolean()
    startedAt = -1
    turned = false
    done = null
    wrongFrames = 0
  }

  private companion object {
    const val TURN = 0.40f
    const val FRONT = 0.20f
  }
}
