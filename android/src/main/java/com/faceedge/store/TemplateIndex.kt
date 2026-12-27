package com.faceedge.store

import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** One person's samples as INT8 vectors, stored back to back. */
class Template(val dims: Int, val data: ByteArray) {
  val count get() = data.size / dims

  init {
    require(dims > 0 && data.isNotEmpty() && data.size % dims == 0) { "Invalid template" }
  }

  companion object {
    fun from(samples: List<FloatArray>): Template {
      val dims = samples.first().size
      val out = ByteArray(dims * samples.size)
      samples.forEachIndexed { i, s ->
        require(s.size == dims)
        quantize(s).copyInto(out, i * dims)
      }
      return Template(dims, out)
    }

    /** Scales to the full INT8 range; length is removed again when scoring. */
    fun quantize(v: FloatArray): ByteArray {
      var max = 0f
      for (f in v) max = maxOf(max, abs(f))
      require(max > 0f)
      return ByteArray(v.size) { (v[it] / max * 127f).roundToInt().toByte() }
    }
  }
}

data class Match(val userId: String, val score: Float)

/** Best and second-best *person*. */
data class SearchResult(val best: Match?, val runnerUp: Match?)

/**
 * Exact in-memory search, partitioned by group. A person's score is the mean of their two most
 * similar samples: in testing this rejected strangers better than the single best sample.
 */
class TemplateIndex {
  private val lock = ReentrantReadWriteLock()
  private val groups = HashMap<String, Group>()

  fun put(groupId: String, userId: String, template: Template): Unit = lock.write {
    val g = groups[groupId]
    if (g != null) require(g.dims == template.dims) { "Template size does not match this group" }
    (g ?: Group(template.dims).also { groups[groupId] = it }).put(userId, template)
  }

  fun remove(groupId: String, userId: String): Boolean = lock.write {
    val g = groups[groupId] ?: return false
    val removed = g.remove(userId)
    if (g.size == 0) groups.remove(groupId)
    removed
  }

  fun clear(): Unit = lock.write { groups.clear() }

  fun contains(groupId: String, userId: String): Boolean =
    lock.read { groups[groupId]?.slots?.containsKey(userId) == true }

  fun size(groupId: String? = null): Int =
    lock.read { if (groupId != null) groups[groupId]?.size ?: 0 else groups.values.sumOf { it.size } }

  fun search(groupId: String, embedding: FloatArray, excludeUserId: String? = null): SearchResult =
    lock.read { groups[groupId]?.search(embedding, excludeUserId) ?: SearchResult(null, null) }

  /** Similarity to one person, or null when that person is not enrolled. */
  fun score(groupId: String, userId: String, embedding: FloatArray): Float? = lock.read {
    val g = groups[groupId] ?: return null
    val slot = g.slots[userId] ?: return null
    g.score(slot, Template.quantize(embedding), g.inverseNorm(embedding))
  }

  private class Group(val dims: Int) {
    val slots = HashMap<String, Int>()
    private val users = ArrayList<String>()
    private var starts = IntArray(16)
    private var counts = IntArray(16)
    private var data = ByteArray(16 * 5 * dims)
    private var inverseNorms = FloatArray(16 * 5)
    private var used = 0

    val size get() = users.size

    fun put(userId: String, t: Template) {
      remove(userId)
      val n = users.size
      if (n == starts.size) {
        starts = starts.copyOf(n * 2)
        counts = counts.copyOf(n * 2)
      }
      if (used + t.count > inverseNorms.size) {
        val capacity = maxOf(inverseNorms.size * 2, used + t.count)
        inverseNorms = inverseNorms.copyOf(capacity)
        data = data.copyOf(capacity * dims)
      }
      t.data.copyInto(data, used * dims)
      for (i in 0 until t.count) inverseNorms[used + i] = inverseNorm(t.data, i * dims)
      users.add(userId)
      slots[userId] = n
      starts[n] = used
      counts[n] = t.count
      used += t.count
    }

    fun remove(userId: String): Boolean {
      val slot = slots.remove(userId) ?: return false
      val start = starts[slot]
      val count = counts[slot]
      data.copyInto(data, start * dims, (start + count) * dims, used * dims)
      inverseNorms.copyInto(inverseNorms, start, start + count, used)
      used -= count
      users.removeAt(slot)
      for (i in slot until users.size) {
        starts[i] = starts[i + 1] - count
        counts[i] = counts[i + 1]
        slots[users[i]] = i
      }
      return true
    }

    fun search(embedding: FloatArray, exclude: String?): SearchResult {
      require(embedding.size == dims)
      val q = Template.quantize(embedding)
      val qn = inverseNorm(q, 0)
      val skip = if (exclude == null) -1 else slots[exclude] ?: -1
      var b1 = -1; var s1 = -2f; var b2 = -1; var s2 = -2f
      for (i in 0 until users.size) {
        if (i == skip) continue
        val s = score(i, q, qn)
        if (s > s1) { b2 = b1; s2 = s1; b1 = i; s1 = s } else if (s > s2) { b2 = i; s2 = s }
      }
      return SearchResult(
        if (b1 >= 0) Match(users[b1], s1) else null,
        if (b2 >= 0) Match(users[b2], s2) else null,
      )
    }

    fun score(slot: Int, q: ByteArray, qn: Float): Float {
      var top = -2f
      var second = -2f
      for (t in starts[slot] until starts[slot] + counts[slot]) {
        val at = t * dims
        var dot = 0
        for (i in 0 until dims) dot += q[i] * data[at + i]
        val s = dot * qn * inverseNorms[t]
        if (s > top) { second = top; top = s } else if (s > second) second = s
      }
      return if (counts[slot] > 1) (top + second) / 2 else top
    }

    fun inverseNorm(embedding: FloatArray) = inverseNorm(Template.quantize(embedding), 0)

    private fun inverseNorm(v: ByteArray, at: Int): Float {
      var sum = 0
      for (i in at until at + dims) sum += v[i] * v[i]
      return if (sum == 0) 0f else (1.0 / sqrt(sum.toDouble())).toFloat()
    }
  }
}
