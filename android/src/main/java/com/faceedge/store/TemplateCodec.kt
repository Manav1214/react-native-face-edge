package com.faceedge.store

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class StoredTemplate(
  val groupId: String, val userId: String, val modelId: String, val createdAt: Long, val template: Template,
)

/** AES-256-GCM with a random nonce in front of the ciphertext. */
object Aes {
  private val random = SecureRandom()

  fun randomBytes(n: Int) = ByteArray(n).also { random.nextBytes(it) }

  fun encrypt(key: ByteArray, plain: ByteArray, aad: ByteArray): ByteArray {
    val nonce = randomBytes(12)
    val c = Cipher.getInstance("AES/GCM/NoPadding")
    c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
    c.updateAAD(aad)
    return nonce + c.doFinal(plain)
  }

  fun decrypt(key: ByteArray, sealed: ByteArray, aad: ByteArray): ByteArray {
    if (sealed.size < 28) throw IOException("Encrypted data is too short")
    val c = Cipher.getInstance("AES/GCM/NoPadding")
    c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, sealed, 0, 12))
    c.updateAAD(aad)
    return c.doFinal(sealed, 12, sealed.size - 12)
  }
}

/** Passphrase-protected file used to move enrolments between devices. */
object TemplateExport {
  private val MAGIC = "FEDGE1".toByteArray()
  private const val ITERATIONS = 210_000
  private const val MAX_ITERATIONS = 2_000_000
  const val MIN_PASSPHRASE = 8

  fun seal(items: List<StoredTemplate>, passphrase: String, iterations: Int = ITERATIONS): ByteArray {
    require(passphrase.length >= MIN_PASSPHRASE) { "Passphrase must have at least $MIN_PASSPHRASE characters" }
    val plain = ByteArrayOutputStream()
    DataOutputStream(plain).use { o ->
      o.writeInt(items.size)
      for (t in items) {
        o.writeUTF(t.groupId); o.writeUTF(t.userId); o.writeUTF(t.modelId)
        o.writeLong(t.createdAt); o.writeInt(t.template.dims); o.writeInt(t.template.data.size)
        o.write(t.template.data)
      }
    }
    val header = ByteArrayOutputStream()
    val salt = Aes.randomBytes(16)
    DataOutputStream(header).use { it.write(MAGIC); it.writeInt(iterations); it.write(salt) }
    val head = header.toByteArray()
    return head + Aes.encrypt(pbkdf2(passphrase, salt, iterations), plain.toByteArray(), head)
  }

  fun open(file: ByteArray, passphrase: String): List<StoredTemplate> {
    val headSize = MAGIC.size + 4 + 16
    if (file.size < headSize || !file.copyOf(MAGIC.size).contentEquals(MAGIC)) throw IOException("Not a FaceEdge export file")
    val head = file.copyOf(headSize)
    val input = DataInputStream(ByteArrayInputStream(head, MAGIC.size, headSize - MAGIC.size))
    val iterations = input.readInt()
    if (iterations !in 1..MAX_ITERATIONS) throw IOException("Export file is damaged")
    val salt = ByteArray(16).also { input.readFully(it) }
    val plain = try {
      Aes.decrypt(pbkdf2(passphrase, salt, iterations), file.copyOfRange(headSize, file.size), head)
    } catch (e: java.security.GeneralSecurityException) {
      throw IOException("Wrong passphrase or damaged file", e)
    }
    DataInputStream(ByteArrayInputStream(plain)).use { i ->
      return List(i.readInt()) {
        val group = i.readUTF(); val user = i.readUTF(); val model = i.readUTF()
        val created = i.readLong(); val dims = i.readInt()
        val data = ByteArray(i.readInt()).also { i.readFully(it) }
        StoredTemplate(group, user, model, created, Template(dims, data))
      }
    }
  }

  /** PBKDF2-HMAC-SHA256, one 32-byte block. Written out because Android only ships it from API 26. */
  internal fun pbkdf2(passphrase: String, salt: ByteArray, iterations: Int): ByteArray {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(passphrase.toByteArray(Charsets.UTF_8), "HmacSHA256"))
    mac.update(salt)
    var u = mac.doFinal(byteArrayOf(0, 0, 0, 1))
    val out = u.copyOf()
    repeat(iterations - 1) {
      u = mac.doFinal(u)
      for (i in out.indices) out[i] = (out[i].toInt() xor u[i].toInt()).toByte()
    }
    return out
  }
}
