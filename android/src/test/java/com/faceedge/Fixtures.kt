package com.faceedge

import com.faceedge.ml.ModelSource
import com.faceedge.ml.RgbaImage
import com.faceedge.ml.SFaceEmbedder
import com.faceedge.pipeline.FaceModels
import java.io.DataInputStream
import java.io.File
import java.util.zip.GZIPInputStream
import kotlin.math.sqrt
import kotlin.random.Random

object Fixtures {
  private val models = File(System.getProperty("faceedge.models")!!)
  private val dir = File(System.getProperty("faceedge.fixtures")!!)
  val source = ModelSource { File(models, it).readBytes() }

  fun loadModels() = FaceModels(source, 4, SFaceEmbedder.SFACE, null)

  fun image(name: String): RgbaImage =
    DataInputStream(GZIPInputStream(File(dir, "$name.rgba.gz").inputStream()).buffered()).use(::readImage)

  fun readImage(d: DataInputStream): RgbaImage {
    val w = d.readInt()
    val h = d.readInt()
    return RgbaImage(w, h, ByteArray(w * h * 4).also { d.readFully(it) })
  }

  class Expected(val box: FloatArray, val landmarks: FloatArray, val liveness: Float, val embedding: FloatArray)

  fun expected(name: String): Expected {
    val rows = File(dir, "$name.txt").readLines().map { l -> l.trim().split(" ").map { it.toFloat() }.toFloatArray() }
    return Expected(rows[0], rows[1], rows[2][0], rows[3])
  }

  fun unit(r: Random, dims: Int = 128) = normalize(FloatArray(dims) { r.nextFloat() * 2 - 1 })

  /** A vector with about the given cosine similarity to [v]. */
  fun near(v: FloatArray, similarity: Float, r: Random): FloatArray {
    val o = unit(r, v.size)
    var d = 0f
    for (i in v.indices) d += o[i] * v[i]
    val side = normalize(FloatArray(v.size) { o[it] - d * v[it] })
    val k = sqrt(1 - similarity * similarity)
    return FloatArray(v.size) { v[it] * similarity + side[it] * k }
  }

  private fun normalize(v: FloatArray): FloatArray {
    val n = sqrt(v.fold(0f) { a, b -> a + b * b })
    return FloatArray(v.size) { v[it] / n }
  }
}
