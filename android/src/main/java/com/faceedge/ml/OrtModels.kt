package com.faceedge.ml

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** Supplies model bytes by file name (Android assets in the app, plain files in tests). */
fun interface ModelSource {
  fun load(name: String): ByteArray
}

/** One ONNX session with a reusable direct input buffer. Not thread-safe: use from one thread. */
class OrtModel(bytes: ByteArray, threads: Int) : AutoCloseable {
  private val env = OrtEnvironment.getEnvironment()
  private val session: OrtSession = OrtSession.SessionOptions().use { options ->
    options.setIntraOpNumThreads(threads)
    options.setInterOpNumThreads(1)
    options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
    // Idle worker threads must sleep, not spin: a kiosk runs all day.
    options.addConfigEntry("session.intra_op.allow_spinning", "0")
    env.createSession(bytes, options)
  }
  private val inputName = session.inputNames.first()
  private var buffer: FloatBuffer = allocate(1)

  private fun allocate(size: Int): FloatBuffer =
    ByteBuffer.allocateDirect(size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

  fun run(input: FloatArray, size: Int, shape: LongArray): Map<String, FloatArray> {
    if (buffer.capacity() != size) buffer = allocate(size)
    buffer.clear()
    buffer.put(input, 0, size)
    buffer.rewind()
    OnnxTensor.createTensor(env, buffer, shape).use { tensor ->
      session.run(mapOf(inputName to tensor)).use { result ->
        return result.associate { (name, value) ->
          val fb = (value as OnnxTensor).floatBuffer
          name to FloatArray(fb.remaining()).also { fb.get(it) }
        }
      }
    }
  }

  override fun close() = session.close()
}
