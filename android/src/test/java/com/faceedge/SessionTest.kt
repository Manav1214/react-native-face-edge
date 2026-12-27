package com.faceedge

import com.faceedge.ml.Face
import com.faceedge.pipeline.*
import com.faceedge.store.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class SessionTest {
  private val r = Random(3)
  private fun hit(a: String, s1: Float, b: String? = null, s2: Float = 0f) =
    SearchResult(Match(a, s1), b?.let { Match(it, s2) })

  @Test fun matchNeedsSeveralAgreeingFrames() {
    val s = IdentifySession(MatchConfig())
    assertEquals(Decision.Pending, s.addSearch(hit("a", .7f)))
    assertEquals(Decision.Pending, s.addSearch(hit("a", .7f)))
    assertEquals("a", (s.addSearch(hit("a", .7f)) as Decision.Matched).userId)
  }

  @Test fun changingPersonRestartsVotes() {
    val s = IdentifySession(MatchConfig())
    s.addSearch(hit("a", .7f)); s.addSearch(hit("a", .7f))
    assertEquals(Decision.Pending, s.addSearch(hit("b", .7f)))
  }

  @Test fun oneWeakFrameDoesNotLoseTheMatch() {
    val s = IdentifySession(MatchConfig())
    s.addSearch(hit("a", .7f)); s.addSearch(hit("a", .7f)); s.addSearch(hit("a", .3f)); s.addSearch(hit("a", .7f))
    val d = s.addSearch(hit("a", .7f)) as Decision.Matched
    assertEquals(.7f, d.score, 1e-4f)
  }

  @Test fun lookAlikesAreAmbiguousAndStrangersUnknown() {
    val s = IdentifySession(MatchConfig(maxFrames = 4))
    var d: Decision = Decision.Pending
    repeat(4) { d = s.addSearch(hit("a", .60f, "b", .58f)) }
    assertEquals(listOf("a", "b"), (d as Decision.Ambiguous).candidates)
    repeat(4) { d = s.addSearch(hit("a", .3f)) }
    assertTrue(d is Decision.Unknown)
    repeat(4) { d = s.addSearch(SearchResult(null, null)) }
    assertTrue(d is Decision.Unknown)
  }

  @Test fun enrollmentSkipsBadFramesAndFinishes() {
    val v = Fixtures.unit(r)
    val s = EnrollSession(5)
    var now = 0L
    assertEquals(EnrollSession.Outcome.ACCEPTED, s.add(Fixtures.near(v, .9f, r), now))
    assertEquals(EnrollSession.Outcome.SKIPPED, s.add(Fixtures.near(v, .9f, r), now + 50))
    now += 300
    assertEquals(EnrollSession.Outcome.SKIPPED, s.add(Fixtures.unit(r), now)) // odd frame
    repeat(3) { now += 300; assertEquals(EnrollSession.Outcome.ACCEPTED, s.add(Fixtures.near(v, .9f, r), now)) }
    now += 300
    assertEquals(EnrollSession.Outcome.COMPLETE, s.add(Fixtures.near(v, .9f, r), now))
    assertEquals(5, s.samples.size)
  }

  @Test fun enrollmentNeverMixesTwoPeople() {
    val s = EnrollSession(5)
    val b = Fixtures.unit(r)
    s.add(Fixtures.unit(r), 0)
    var last = EnrollSession.Outcome.SKIPPED
    for (i in 1..4) last = s.add(Fixtures.near(b, .95f, r), i * 300L)
    assertEquals(EnrollSession.Outcome.RESTARTED, last)
    assertEquals(0, s.samples.size)
  }

  private fun face(yaw: Float, x: Float = 100f, w: Float = 150f, down: Float = 0f) = Face(
    x, 100f, w, w * 1.2f, .9f,
    floatArrayOf(x + 40, 160f, x + 100, 160f, x + 70 + yaw * 60, 195f + down, x + 48, 230f, x + 92, 230f),
  )

  @Test fun qualityReasons() {
    val g = QualityGate()
    fun q(vararg f: Face, enroll: Boolean = true) = g.checkFace(f.toList(), 480, 640, enroll)
    assertEquals(Quality.NO_FACE, q())
    assertEquals(Quality.OK, q(face(0f)))
    assertEquals(Quality.LOOK_STRAIGHT, q(face(.5f)))
    assertEquals(Quality.LOOK_STRAIGHT, q(face(0f, down = 32f)))
    assertEquals(Quality.MOVE_CLOSER, q(face(0f, w = 60f)))
    assertEquals(Quality.MULTIPLE_FACES, q(face(0f), face(0f, w = 100f)))
    assertEquals(Quality.OK, q(face(0f), face(0f, w = 100f), enroll = false))
    assertEquals(Quality.MORE_LIGHT, g.checkPixels(FloatArray(112 * 112 * 3) { 10f }, 112))
    assertEquals(Quality.LESS_LIGHT, g.checkPixels(FloatArray(112 * 112 * 3) { 250f }, 112))
    assertEquals(Quality.HOLD_STILL, g.checkPixels(FloatArray(112 * 112 * 3) { 120f }, 112))
  }

  @Test fun headTurnMustGoTheRightWayAndComeBack() {
    val c = HeadTurnChallenge(Random(1))
    val left = c.update(face(0f), 0) == HeadTurnChallenge.Step.TURN_LEFT
    val sign = if (left) 1f else -1f
    assertEquals(HeadTurnChallenge.Step.LOOK_STRAIGHT, c.update(face(.5f * sign), 100))
    assertEquals(HeadTurnChallenge.Step.PASSED, c.update(face(0f), 200))

    val wrong = HeadTurnChallenge(Random(1))
    wrong.update(face(0f), 0)
    repeat(3) { wrong.update(face(-.5f * sign), 100) }
    assertEquals(HeadTurnChallenge.Step.FAILED, wrong.update(face(0f), 200))

    val still = HeadTurnChallenge(Random(1))
    still.update(face(0f), 0)
    assertEquals(HeadTurnChallenge.Step.FAILED, still.update(face(0f), 9000))
  }

  private class Feed(val p: PassiveLiveness = PassiveLiveness(), val stepMs: Long = 250) {
    var now = 0L
    fun add(vararg scores: Float): PassiveLiveness.State {
      for (s in scores) { now += stepMs; p.add(s, now) }
      return p.state
    }
    fun add(n: Int, score: Float) = add(*FloatArray(n) { score })
  }

  @Test fun livenessNeedsAnUnbrokenRun() {
    val f = Feed()
    assertEquals(PassiveLiveness.State.PENDING, f.add(3, .95f))
    assertEquals(PassiveLiveness.State.LIVE, f.add(.95f))
    // The first version averaged scores, so 1.0, 1.0, 0.1 passed. Now one bad frame cancels everything.
    val g = Feed()
    repeat(5) { assertEquals(PassiveLiveness.State.PENDING, g.add(1f, 1f, 1f, .1f)) }
    assertEquals(PassiveLiveness.State.SPOOF, g.add(1f, 1f, 1f, .1f))
  }

  @Test fun fastCamerasDoNotShortenTheCheck() {
    val f = Feed(stepMs = 30)
    assertEquals(PassiveLiveness.State.PENDING, f.add(20, 1f))
    assertEquals(PassiveLiveness.State.LIVE, f.add(5, 1f))
    // Half a second of blur is not a fake.
    assertEquals(PassiveLiveness.State.PENDING, Feed(stepMs = 30).add(17, 0f))
  }

  @Test fun oddFramesOverTimeDoNotAddUpToSpoof() {
    val f = Feed()
    repeat(10) {
      assertEquals(PassiveLiveness.State.LIVE, f.add(4, .95f))
      assertEquals(PassiveLiveness.State.PENDING, f.add(.1f))
    }
  }

  @Test fun unjudgedFramesAreNeitherLiveNorSpoof() {
    val f = Feed()
    repeat(20) { f.add(3, 1f); f.p.interrupt(); assertEquals(PassiveLiveness.State.PENDING, f.p.state) }
  }

  @Test fun tooCloseForLiveness() {
    val g = QualityGate()
    assertEquals(Quality.MOVE_BACK, g.checkFraming(face(0f, w = 225f), 480, 640)) // the recorded failure
    assertEquals(Quality.OK, g.checkFraming(face(0f, w = 170f), 480, 640))
  }

  @Test fun rejectedFaceMustBeMoreConvincing() {
    val f = Feed()
    assertEquals(PassiveLiveness.State.SPOOF, f.add(6, 0f))
    f.p.retryAfterSpoof()
    assertEquals(PassiveLiveness.State.PENDING, f.add(7, 1f))
    assertEquals(PassiveLiveness.State.LIVE, f.add(1f))
    f.p.reset()
    assertEquals(PassiveLiveness.State.LIVE, f.add(4, 1f))
  }
}
