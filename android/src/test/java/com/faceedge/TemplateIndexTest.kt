package com.faceedge

import com.faceedge.store.Template
import com.faceedge.store.TemplateIndex
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class TemplateIndexTest {
  private val r = Random(7)
  private fun template(v: FloatArray, n: Int = 5) = Template.from(List(n) { Fixtures.near(v, 0.9f, r) })

  @Test fun findsTheRightPersonAndRunnerUp() {
    val index = TemplateIndex()
    val people = List(200) { Fixtures.unit(r) }
    people.forEachIndexed { i, v -> index.put("g", "u$i", template(v)) }
    people.forEachIndexed { i, v ->
      val hit = index.search("g", v)
      assertEquals("u$i", hit.best!!.userId)
      assertNotEquals("u$i", hit.runnerUp!!.userId)
      assertEquals(0.9f, hit.best!!.score, 0.02f)
      assertEquals(hit.best!!.score, index.score("g", "u$i", v)!!, 1e-6f)
    }
  }

  @Test fun removeAndReplaceKeepOthersIntact() {
    val index = TemplateIndex()
    val people = List(60) { Fixtures.unit(r) }
    people.forEachIndexed { i, v -> index.put("g", "u$i", template(v, 1 + i % 5)) }
    for (i in 0 until 60 step 3) assertTrue(index.remove("g", "u$i"))
    assertFalse(index.remove("g", "u0"))
    index.put("g", "u1", template(people[0]))
    assertEquals(40, index.size("g"))
    assertEquals("u1", index.search("g", people[0]).best!!.userId)
    for (i in 2 until 60) if (i % 3 != 0) assertEquals("u$i", index.search("g", people[i]).best!!.userId)
    assertNull(index.score("g", "u3", people[3]))
  }

  @Test fun groupsAreSeparate() {
    val index = TemplateIndex()
    val v = Fixtures.unit(r)
    index.put("a", "x", template(v))
    assertNull(index.search("b", v).best)
    assertNull(index.search("a", v, excludeUserId = "x").best)
    assertFalse(index.contains("b", "x"))
  }

  @Test fun searchSpeed() {
    val index = TemplateIndex()
    var people = 0
    for (target in intArrayOf(200, 2_000, 20_000)) { // 1k, 10k and 100k samples
      while (people < target) index.put("g", "u${people++}", Template.from(List(5) { Fixtures.unit(r) }))
      val q = Fixtures.unit(r)
      repeat(50) { index.search("g", q) }
      val times = LongArray(30) { val t = System.nanoTime(); index.search("g", q); System.nanoTime() - t }.sorted()
      println("search ${target * 5} samples: median ${times[15] / 1e6} ms")
    }
  }
}
