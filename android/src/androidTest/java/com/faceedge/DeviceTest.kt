package com.faceedge

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.faceedge.ml.RgbaImage
import com.faceedge.ml.SFaceEmbedder
import com.faceedge.pipeline.*
import com.faceedge.store.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.DataInputStream
import java.io.File
import kotlin.random.Random

@RunWith(AndroidJUnit4::class)
class DeviceTest {
  private val fixtures: Context = InstrumentationRegistry.getInstrumentation().context
  private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

  private fun log(s: String) = Log.i("FaceEdgeTest", s)

  // Android packaging unpacks .gz assets and drops the extension.
  @Test fun modelsMatchReferenceAndSpeed() {
    val image = DataInputStream(fixtures.assets.open("portrait.rgba").buffered()).use { d ->
      val w = d.readInt(); val h = d.readInt()
      RgbaImage(w, h, ByteArray(w * h * 4).also { d.readFully(it) })
    }
    val want = fixtures.assets.open("portrait.txt").bufferedReader().readLines()[3].trim().split(" ").map { it.toFloat() }.toFloatArray()
    for (threads in intArrayOf(1, 2, 4)) {
      val t0 = SystemClock.elapsedRealtime()
      FaceModels({ n -> context.assets.open("faceedge/$n").use { it.readBytes() } }, threads, SFaceEmbedder.SFACE, null).use { m ->
        val load = SystemClock.elapsedRealtime() - t0
        val aligner = FaceAligner(112, m.embedder.spec.order)
        var cosine = 0f
        val ms = Array(4) { ArrayList<Double>() }
        fun <T> timed(i: Int, f: () -> T): T { val t = System.nanoTime(); return f().also { ms[i].add((System.nanoTime() - t) / 1e6) } }
        repeat(40) {
          val face = timed(0) { m.detector.detect(image).first() }
          val aligned = timed(1) { aligner.align(image, face) }
          timed(2) { m.liveness.score(image, face) }
          cosine = dot(timed(3) { m.embedder.embed(aligned) }, want)
        }
        val med = ms.map { l -> l.drop(10).sorted()[15] }
        log("threads=$threads load=${load}ms detect=%.1f align=%.1f liveness=%.1f embed=%.1f total=%.1f ms cosine=%.4f"
          .format(med[0], med[1], med[2], med[3], med.sum(), cosine))
        assertTrue(cosine >= 0.99f)
      }
    }
  }

  @Test fun storeSurvivesReopenAndHidesTemplates() {
    TemplateStore(context).use { it.clear() }
    val t = Template.from(List(5) { i -> val r = Random(i); FloatArray(128) { r.nextFloat() - .5f } })
    val items = List(1000) { StoredTemplate("g", "u$it", "m", 1L, t) }
    TemplateStore(context).use { it.save(items) }
    val start = SystemClock.elapsedRealtime()
    TemplateStore(context).use { s ->
      val back = s.loadAll()
      log("loaded ${back.size} people in ${SystemClock.elapsedRealtime() - start} ms")
      assertEquals(1000, back.size)
      assertArrayEquals(t.data, back[0].template.data)
      assertTrue(s.delete("g", "u5"))
      assertEquals(999, s.list("g", "m").size)
    }
    val dir = File(context.noBackupFilesDir, "faceedge")
    val raw = String(File(dir, "templates.db").readBytes(), Charsets.ISO_8859_1)
    assertFalse(raw.contains(String(t.data.copyOf(32), Charsets.ISO_8859_1)))
    assertTrue(File(dir, "data.key").delete())
    TemplateStore(context).use { s -> assertThrows(KeyLostException::class.java) { s.loadAll() } }
    TemplateStore(context).use { s -> s.clear(); assertEquals(0, s.loadAll().size); s.save(items.take(1)); s.clear() }
  }

  @Test fun searchSpeed() {
    val index = TemplateIndex()
    val r = Random(1)
    fun v() = FloatArray(128) { r.nextFloat() - .5f }
    var n = 0
    for (people in intArrayOf(200, 2000, 20000)) {
      while (n < people) index.put("g", "u${n++}", Template.from(List(5) { v() }))
      val q = v()
      repeat(30) { index.search("g", q) }
      val times = LongArray(30) { val s = System.nanoTime(); index.search("g", q); System.nanoTime() - s }.sorted()
      log("search ${people * 5} samples median %.2f ms".format(times[15] / 1e6))
    }
  }
}
