package com.faceedge.pipeline

import com.faceedge.ml.EmbeddingModelSpec
import com.faceedge.ml.Face
import com.faceedge.ml.LivenessDetector
import com.faceedge.ml.LivenessScore
import com.faceedge.ml.ModelSource
import com.faceedge.ml.OrtModel
import com.faceedge.ml.RgbaImage
import com.faceedge.ml.SFaceEmbedder
import com.faceedge.ml.YuNetDetector
import com.faceedge.store.Template
import com.faceedge.store.TemplateIndex

/** Loaded models. Create once and reuse; loading is the slow part. */
class FaceModels(source: ModelSource, threads: Int, spec: EmbeddingModelSpec, customModel: ByteArray?) : AutoCloseable {
  val detector: YuNetDetector
  val embedder: SFaceEmbedder
  val liveness: LivenessDetector

  init {
    val opened = ArrayList<AutoCloseable>()
    fun open(bytes: ByteArray) = OrtModel(bytes, threads).also { opened.add(it) }
    try {
      detector = YuNetDetector(open(source.load("yunet.onnx")))
      embedder = SFaceEmbedder(open(customModel ?: source.load("sface_w8.onnx")), spec)
      liveness = LivenessDetector(open(source.load("fas_v2.onnx")), open(source.load("fas_v1se.onnx")), open(source.load("fas_texture.onnx")))
    } catch (e: Throwable) {
      opened.forEach { it.close() }
      throw e
    }
  }

  override fun close() {
    detector.close()
    embedder.close()
    liveness.close()
  }
}

enum class Mode { IDLE, ENROLL, IDENTIFY, VERIFY }

data class SessionConfig(
  val mode: Mode = Mode.IDLE,
  val groupId: String = "default",
  val userId: String? = null,
  val liveness: LivenessMode = LivenessMode.PASSIVE,
  val samples: Int = 5,
  val allowDuplicate: Boolean = false,
  val cooldownMs: Long = 30_000,
  val timeoutMs: Long = 0,
  /** Confirm every match and enrolment with [ScreenFlash]. */
  val screenFlash: Boolean = false,
)

/** All callbacks arrive on the thread that calls [FacePipeline.process]. */
interface PipelineListener {
  fun onQuality(quality: Quality)
  /** Raw model scores for one frame. For calibration only. */
  fun onLivenessScore(score: LivenessScore, face: Face) = Unit
  /** Fill the screen with this colour, or stop when null. */
  fun onFlashColor(color: ScreenFlash.Color?) = Unit
  fun onFlashFinished(flash: ScreenFlash) = Unit
  fun onLivenessPrompt(step: HeadTurnChallenge.Step)
  fun onEnrollProgress(captured: Int, required: Int)
  /** Persist and index the template. */
  fun onEnrollComplete(groupId: String, userId: String, template: Template)
  fun onDuplicate(userId: String, existingUserId: String, score: Float)
  /** [status] is matched, unknown, ambiguous or spoof. */
  fun onResult(status: String, userId: String?, score: Float, candidates: List<String>)
  fun onFailure(code: String, message: String)
}

/** Turns camera frames into enrolment and attendance events. Call from one thread. */
class FacePipeline(
  private val models: FaceModels,
  private val index: TemplateIndex,
  private val session: SessionConfig,
  private val match: MatchConfig,
  private val listener: PipelineListener,
  private val diagnostics: Diagnostics = Diagnostics(),
  private val gate: QualityGate = QualityGate(),
) {
  private val aligner = FaceAligner(models.embedder.spec.inputSize, models.embedder.spec.order)
  private val enroll = EnrollSession(session.samples)
  private val identify = IdentifySession(match)
  private val passive = PassiveLiveness()
  private val challenge = HeadTurnChallenge()
  private val reportedAt = HashMap<String, Long>()

  private var tracked: Face? = null
  private var trackedAt = 0L
  private var lastQuality: Quality? = null
  private var lastPrompt: HeadTurnChallenge.Step? = null
  private var startedAt = -1L
  private var finished = session.mode == Mode.IDLE
  private var quietUntil = 0L
  private var spoofUntil = 0L

  private var flash: ScreenFlash? = null
  private var flashFace = FloatArray(0)
  private var afterFlash: (() -> Unit)? = null

  /** A decision reached before the face was proven live. */
  private var held: Decision? = null

  /** Time a face was last in view, so the camera can slow down when nobody is there. */
  var lastFaceMs = 0L
    private set

  fun process(image: RgbaImage, nowMs: Long) {
    if (finished) return
    if (startedAt < 0) {
      startedAt = nowMs
      lastFaceMs = nowMs
    }
    if (session.timeoutMs > 0 && nowMs - startedAt > session.timeoutMs) {
      finished = true
      listener.onFailure("timeout", "No result within ${session.timeoutMs} ms")
      return
    }

    if (flash?.expire(nowMs) == true) failFlash(nowMs)

    val faces = diagnostics.time(Stage.DETECT) { models.detector.detect(image) }
    val face = faces.firstOrNull()
    if (face != null) {
      lastFaceMs = nowMs
      follow(face, nowMs)
    }

    var quality = gate.checkFace(faces, image.width, image.height, session.mode == Mode.ENROLL)

    // The head turn deliberately leaves the "look straight" range, so it runs before that check.
    if (session.liveness == LivenessMode.ACTIVE && face != null && !challenge.passed &&
      (quality == Quality.OK || quality == Quality.LOOK_STRAIGHT)
    ) {
      report(Quality.OK)
      runChallenge(face, nowMs)
      return
    }
    if (quality == Quality.OK && face != null && session.liveness != LivenessMode.OFF) {
      quality = gate.checkFraming(face, image.width, image.height)
      // Not judged, so not evidence of a fake. It is no evidence of a live person either.
      if (quality != Quality.OK) {
        passive.interrupt()
        resetVotes()
      }
    }
    if (quality != Quality.OK || face == null) return report(quality)

    val aligned = diagnostics.time(Stage.ALIGN) { aligner.align(image, face) }
    // Coloured light confuses the lighting check and the passive models, which have already passed.
    flash?.let { return runFlash(it, aligned, nowMs) }
    quality = gate.checkPixels(aligned, models.embedder.spec.inputSize)
    report(quality)
    if (quality != Quality.OK || nowMs < quietUntil) return

    if (session.liveness != LivenessMode.OFF) {
      val score = diagnostics.time(Stage.LIVENESS) { models.liveness.score(image, face) }
      listener.onLivenessScore(score, face)
      val state = passive.add(score.value, nowMs)
      if (state == PassiveLiveness.State.SPOOF) {
        listener.onResult("spoof", null, score.value, emptyList())
        resetVotes()
        enroll.reset()
        challenge.reset()
        lastPrompt = null
        passive.retryAfterSpoof()
        spoofUntil = nowMs + SPOOF_PAUSE_MS
        quietUntil = spoofUntil
        return
      }
      // Only frames from an unbroken passing run may be used. Matching votes are collected during
      // the run to save time, but nothing is reported until the run proves the face live.
      if (!passive.running) {
        resetVotes()
        return
      }
      if (state != PassiveLiveness.State.LIVE && session.mode == Mode.ENROLL) return
    }

    val embedding = diagnostics.time(Stage.EMBED) { models.embedder.embed(aligned) }
    if (session.mode == Mode.ENROLL) runEnroll(embedding, nowMs) else runMatch(embedding, nowMs)
  }

  private val live get() = session.liveness == LivenessMode.OFF || passive.state == PassiveLiveness.State.LIVE

  /** Votes and liveness only count for one continuous face, so people cannot swap midway. */
  private fun follow(face: Face, nowMs: Long) {
    val last = tracked
    if (last != null && (nowMs - trackedAt > LOST_MS || last.iou(face) < 0.2f)) {
      resetPerson()
      // A new person need not wait for the last result to clear, but a rejected fake must.
      if (session.mode == Mode.IDENTIFY && nowMs >= spoofUntil) quietUntil = 0
    }
    tracked = face
    trackedAt = nowMs
  }

  private fun resetVotes() {
    identify.reset()
    held = null
  }

  private fun resetPerson() {
    endFlash()
    resetVotes()
    passive.reset()
    challenge.reset()
    lastPrompt = null
  }

  private fun runChallenge(face: Face, nowMs: Long) {
    if (nowMs < quietUntil) return
    val step = challenge.update(face, nowMs)
    if (step != lastPrompt) {
      lastPrompt = step
      listener.onLivenessPrompt(step)
    }
    if (step == HeadTurnChallenge.Step.FAILED) {
      listener.onResult("spoof", null, 0f, emptyList())
      resetPerson()
      quietUntil = nowMs + RETRY_MS
    }
  }

  private fun runEnroll(embedding: FloatArray, nowMs: Long) {
    val user = session.userId ?: return
    if (!enroll.isComplete) {
      val outcome = enroll.add(embedding, nowMs)
      if (outcome != EnrollSession.Outcome.SKIPPED) listener.onEnrollProgress(enroll.samples.size, enroll.required)
    }
    if (!enroll.isComplete || !live) return

    if (!session.allowDuplicate) {
      val hits = enroll.samples.mapNotNull { index.search(session.groupId, it, user).best }
        .filter { it.score >= match.identifyThreshold }
        .groupBy { it.userId }
      val top = hits.maxByOrNull { it.value.size }
      if (top != null && top.value.size * 2 > enroll.required) {
        finished = true
        listener.onDuplicate(user, top.key, top.value.maxOf { it.score })
        return
      }
    }
    confirm(embedding, nowMs) {
      finished = true
      listener.onEnrollComplete(session.groupId, user, Template.from(enroll.samples))
    }
  }

  private fun runMatch(embedding: FloatArray, nowMs: Long) {
    val decision = diagnostics.time(Stage.MATCH) {
      if (session.mode == Mode.VERIFY) {
        val user = session.userId ?: return
        val score = index.score(session.groupId, user, embedding)
        if (score == null) {
          finished = true
          listener.onFailure("not-enrolled", "User is not enrolled in this group")
          return
        }
        identify.addVerify(user, score)
      } else {
        identify.addSearch(index.search(session.groupId, embedding))
      }
    }
    if (!live) {
      if (decision != Decision.Pending) held = decision
      return
    }
    report(held?.takeIf { decision == Decision.Pending } ?: decision, embedding, nowMs)
    held = null
  }

  /** Runs [action] now, or after the screen flash proves the face is real. */
  private fun confirm(embedding: FloatArray, nowMs: Long, action: () -> Unit) {
    if (!session.screenFlash) return action()
    flashFace = embedding
    afterFlash = action
    flash = ScreenFlash(nowMs).also { listener.onFlashColor(it.color) }
  }

  private fun runFlash(f: ScreenFlash, aligned: FloatArray, nowMs: Long) {
    if (!f.ready(nowMs)) return
    val shown = f.color
    val spec = models.embedder.spec
    val same = dot(diagnostics.time(Stage.EMBED) { models.embedder.embed(aligned) }, flashFace)
    when (f.add(ScreenFlash.skin(aligned, spec.inputSize, spec.order), same, nowMs)) {
      ScreenFlash.State.RUNNING -> if (f.color != shown) listener.onFlashColor(f.color)
      ScreenFlash.State.FAILED -> failFlash(nowMs)
      ScreenFlash.State.PASSED -> {
        val action = afterFlash
        diagnostics.flash(f)
        listener.onFlashFinished(f)
        endFlash()
        action?.invoke()
      }
    }
  }

  /** Not reported as spoof: sunlight or movement can hide the reflection of a real person. */
  private fun failFlash(nowMs: Long) {
    flash?.let { diagnostics.flash(it); listener.onFlashFinished(it) }
    resetPerson()
    enroll.reset()
    spoofUntil = nowMs + RETRY_MS
    quietUntil = spoofUntil
  }

  private fun endFlash() {
    if (flash == null) return
    flash = null
    afterFlash = null
    listener.onFlashColor(null)
  }

  private fun report(decision: Decision, embedding: FloatArray, nowMs: Long) {
    when (decision) {
      Decision.Pending -> return
      is Decision.Matched -> {
        val last = reportedAt[decision.userId]
        // Checked before the flash, so people who are already marked are not flashed again.
        if (last != null && nowMs - last < session.cooldownMs) {
          quietUntil = nowMs + RETRY_MS
          return
        }
        confirm(embedding, nowMs) {
          if (session.mode == Mode.VERIFY) finished = true
          reportedAt[decision.userId] = trackedAt
          listener.onResult("matched", decision.userId, decision.score, emptyList())
          quietUntil = trackedAt + RETRY_MS
        }
      }
      // Not final: the same person keeps being tried without having to do anything.
      is Decision.Ambiguous -> {
        listener.onResult("ambiguous", null, decision.score, decision.candidates)
        quietUntil = nowMs + RETRY_MS
      }
      is Decision.Unknown -> {
        listener.onResult("unknown", null, decision.score, emptyList())
        quietUntil = nowMs + RETRY_MS
      }
    }
  }

  private fun report(quality: Quality) {
    diagnostics.frame(quality)
    if (quality != lastQuality) {
      lastQuality = quality
      listener.onQuality(quality)
    }
  }

  private companion object {
    const val LOST_MS = 600L
    const val RETRY_MS = 1500L
    const val SPOOF_PAUSE_MS = 3000L
  }
}
