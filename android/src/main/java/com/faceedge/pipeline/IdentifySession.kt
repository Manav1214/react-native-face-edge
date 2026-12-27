package com.faceedge.pipeline

import com.faceedge.store.SearchResult

data class MatchConfig(
  /** Lowest similarity accepted when searching everyone (1:N). */
  val identifyThreshold: Float = 0.50f,
  /** How far the best person must be ahead of the next best. */
  val margin: Float = 0.06f,
  /** Lowest similarity accepted when checking one claimed person (1:1). */
  val verifyThreshold: Float = 0.45f,
  /** Frames that must agree before a match is reported. */
  val votes: Int = 3,
  /** Good frames without a match before reporting unknown. */
  val maxFrames: Int = 8,
)

sealed class Decision {
  object Pending : Decision()
  data class Matched(val userId: String, val score: Float) : Decision()
  data class Ambiguous(val candidates: List<String>, val score: Float) : Decision()
  data class Unknown(val score: Float) : Decision()
}

/** Combines single-frame results for one tracked face into one decision. */
class IdentifySession(private val config: MatchConfig) {
  private var streakUser: String? = null
  private var streak = 0
  private var streakScore = 0f
  private var frames = 0
  private var bestScore = -1f
  private var ambiguous: Pair<String, String>? = null
  private var ambiguousFrames = 0

  fun addSearch(r: SearchResult): Decision {
    val best = r.best
    val second = r.runnerUp
    if (best == null || best.score < config.identifyThreshold) return add(null, best?.score ?: -1f)
    if (second != null && best.score - second.score < config.margin) {
      ambiguousFrames++
      ambiguous = best.userId to second.userId
      return add(null, best.score)
    }
    return add(best.userId, best.score)
  }

  fun addVerify(userId: String, score: Float): Decision =
    add(if (score >= config.verifyThreshold) userId else null, score)

  private fun add(user: String?, score: Float): Decision {
    frames++
    bestScore = maxOf(bestScore, score)
    if (user != null) {
      if (user != streakUser) {
        streak = 0
        streakScore = 0f
        streakUser = user
      }
      streak++
      streakScore += score
      if (streak >= config.votes) return Decision.Matched(user, streakScore / streak).also { reset() }
    } else {
      // A weak frame costs one vote instead of discarding the whole attempt.
      if (streak > 0) {
        streakScore -= streakScore / streak
        streak--
      }
    }
    if (frames < config.maxFrames) return Decision.Pending
    val pair = ambiguous
    val decision =
      if (pair != null && ambiguousFrames * 2 >= frames) Decision.Ambiguous(pair.toList(), bestScore)
      else Decision.Unknown(bestScore)
    reset()
    return decision
  }

  fun reset() {
    streakUser = null
    streak = 0
    streakScore = 0f
    frames = 0
    bestScore = -1f
    ambiguous = null
    ambiguousFrames = 0
  }
}
