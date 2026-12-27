package com.faceedge

import com.faceedge.ml.RgbaImage
import com.faceedge.pipeline.*
import com.faceedge.store.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.File
import java.util.zip.GZIPInputStream

/** Runs the whole pipeline. The large test needs FACEEDGE_BUNDLE (photos are not in the repository). */
class EndToEndTest {
  private class Recorder(val index: TemplateIndex) : PipelineListener {
    val results = ArrayList<Pair<String, String?>>()
    var enrolled = false
    var duplicateOf: String? = null
    override fun onQuality(quality: Quality) = Unit
    override fun onLivenessPrompt(step: HeadTurnChallenge.Step) = Unit
    override fun onEnrollProgress(captured: Int, required: Int) = Unit
    override fun onEnrollComplete(groupId: String, userId: String, template: Template) {
      index.put(groupId, userId, template); enrolled = true
    }
    override fun onDuplicate(userId: String, existingUserId: String, score: Float) { duplicateOf = existingUserId }
    override fun onResult(status: String, userId: String?, score: Float, candidates: List<String>) { results.add(status to userId) }
    override fun onFailure(code: String, message: String) = error("$code $message")
  }

  private fun play(models: FaceModels, index: TemplateIndex, config: SessionConfig, frames: List<RgbaImage>, d: Diagnostics = Diagnostics(), gate: QualityGate = QualityGate()): Recorder {
    val rec = Recorder(index)
    val p = FacePipeline(models, index, config, MatchConfig(), rec, d, gate)
    for ((i, f) in frames.withIndex()) {
      p.process(f, i * 100L)
      if (rec.results.isNotEmpty() || rec.enrolled || rec.duplicateOf != null) break
    }
    return rec
  }

  @Test fun enrollsIdentifiesRefusesDuplicatesAndPhotos() = Fixtures.loadModels().use { models ->
    val index = TemplateIndex()
    val person = Fixtures.image("portrait").let { image -> List(50) { image } }
    assertTrue(play(models, index, SessionConfig(Mode.ENROLL, userId = "astronaut"), person).enrolled)
    assertEquals(listOf("matched" to "astronaut"), play(models, index, SessionConfig(Mode.IDENTIFY), person).results)
    assertEquals("astronaut", play(models, index, SessionConfig(Mode.ENROLL, userId = "again"), person).duplicateOf)
    assertEquals(listOf("matched" to "astronaut"), play(models, index, SessionConfig(Mode.VERIFY, userId = "astronaut"), person).results)

    val other = Fixtures.image("liveness_T1").let { image -> List(12) { image } }
    assertEquals("unknown", play(models, index, SessionConfig(Mode.IDENTIFY), other).results.first().first)
    // Enrolled under their own faces, printed photos must still never be accepted.
    for (fake in listOf("liveness_F1", "liveness_F2")) {
      val image = Fixtures.image(fake)
      val face = models.detector.detect(image).first()
      val v = models.embedder.embed(FaceAligner(112, models.embedder.spec.order).align(image, face))
      index.put("default", fake, Template.from(List(5) { v }))
      val statuses = play(models, index, SessionConfig(Mode.IDENTIFY), List(12) { image }).results.map { it.first }
      println("$fake -> $statuses")
      assertTrue("$fake accepted", "matched" !in statuses)
    }
    // F1 is turned sideways and F2 is too close, so both were skipped above. The models must reject F2 too.
    val f2 = Fixtures.image("liveness_F2").let { image -> List(30) { image } }
    val anyDistance = QualityGate(QualityConfig(minBackground = 0f))
    assertEquals("spoof", play(models, index, SessionConfig(Mode.IDENTIFY), f2, gate = anyDistance).results.first().first)
  }

  @Test fun screenFlashBlocksAPictureThatDoesNotReflect() = Fixtures.loadModels().use { models ->
    val index = TemplateIndex()
    val person = Fixtures.image("portrait").let { image -> List(60) { image } }
    assertFalse(play(models, index, SessionConfig(Mode.ENROLL, userId = "a", screenFlash = true), person).enrolled)
    assertTrue(play(models, index, SessionConfig(Mode.ENROLL, userId = "a"), person).enrolled)
    assertEquals(emptyList<Any>(), play(models, index, SessionConfig(Mode.IDENTIFY, screenFlash = true), person).results)
    assertEquals("matched", play(models, index, SessionConfig(Mode.IDENTIFY), person).results.first().first)
  }

  @Test fun recognisesRealPeopleAndRejectsStrangers() {
    val path = System.getenv("FACEEDGE_BUNDLE")
    assumeTrue("FACEEDGE_BUNDLE not set", path != null)
    val people = LinkedHashMap<String, MutableList<RgbaImage>>()
    val strangers = ArrayList<RgbaImage>()
    DataInputStream(GZIPInputStream(File(path!!).inputStream(), 1 shl 16).buffered(1 shl 20)).use { d ->
      repeat(d.readInt()) {
        val name = String(ByteArray(d.readShort().toInt()).also { d.readFully(it) })
        val image = Fixtures.readImage(d)
        if (name.startsWith("!")) strangers.add(image) else people.getOrPut(name) { ArrayList() }.add(image)
      }
    }
    Fixtures.loadModels().use { models ->
      val index = TemplateIndex()
      val d = Diagnostics()
      // Press photos are not live camera frames, so liveness is off; each photo plays for 1 second.
      val off = LivenessMode.OFF
      val enrolled = people.filter { (name, images) ->
        play(models, index, SessionConfig(Mode.ENROLL, userId = name, liveness = off), images.take(9).flatMap { i -> List(8) { i } }, d).enrolled
      }
      var right = 0; var wrong = 0; var missed = 0
      for ((name, images) in enrolled) for (image in images.drop(9)) {
        val r = play(models, index, SessionConfig(Mode.IDENTIFY, liveness = off), List(10) { image }, d).results
        val hit = r.firstOrNull { it.first == "matched" }
        if (hit == null) missed++ else if (hit.second == name) right++ else wrong++
      }
      val accepted = strangers.count { s ->
        play(models, index, SessionConfig(Mode.IDENTIFY, liveness = off), List(10) { s }, d).results.any { it.first == "matched" }
      }
      println("enrolled ${enrolled.size}/${people.size}; right $right wrong $wrong missed $missed; strangers accepted $accepted/${strangers.size}")
      println("quality ${d.qualityCounts()}")
      println("average ms ${d.averageMs()}")
      assertEquals(0, wrong)
      assertTrue(accepted <= 1)
    }
  }
}
