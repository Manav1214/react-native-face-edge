package com.faceedge

import com.faceedge.pipeline.FaceAligner
import com.faceedge.pipeline.dot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Kotlin code must give the same results as the OpenCV reference. */
class ModelParityTest {
  @Test fun matchesPythonReference() = Fixtures.loadModels().use { models ->
    for (name in listOf("portrait", "liveness_F1", "liveness_F2", "liveness_T1")) {
      val image = Fixtures.image(name)
      val want = Fixtures.expected(name)
      val face = models.detector.detect(image).first()
      for (i in 0 until 10) assertEquals("$name landmark $i", want.landmarks[i], face.landmarks[i], 2f)
      val spec = models.embedder.spec
      val embedding = models.embedder.embed(FaceAligner(spec.inputSize, spec.order).align(image, face))
      val cosine = dot(embedding, want.embedding)
      val score = models.liveness.score(image, face)
      val live = score.context
      println("$name cosine=$cosine liveness=$live expected=${want.liveness} texture=${score.texture}")
      val real = name == "portrait" || name == "liveness_T1"
      assertTrue("$name texture ${score.texture}", if (real) score.texture > 0.9f else score.texture < 0.1f)
      assertTrue("$name cosine $cosine", cosine >= 0.99f)
      assertEquals("$name liveness", want.liveness, live, 0.1f)
    }
  }
}
