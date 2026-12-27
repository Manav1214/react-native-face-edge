package com.faceedge.store

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class KeyLostException(cause: Throwable?) :
  IOException("Stored faces can no longer be decrypted. Call clearAll() and enrol again.", cause)

/**
 * Encrypted templates on disk, outside Android backups. Templates are sealed with a random data
 * key, and that key is sealed by a non-exportable Android Keystore key. (Using the Keystore key for
 * every row would make loading thousands of people very slow.)
 */
class TemplateStore(context: Context) : AutoCloseable {
  private val dir = File(context.noBackupFilesDir, "faceedge").apply { mkdirs() }
  private val keyFile = File(dir, "data.key")
  private val helper = object : SQLiteOpenHelper(context, File(dir, "templates.db").absolutePath, null, 1) {
    override fun onCreate(db: SQLiteDatabase) = db.execSQL(
      "CREATE TABLE templates(group_id TEXT NOT NULL, user_id TEXT NOT NULL, model_id TEXT NOT NULL, " +
        "created_at INTEGER NOT NULL, sealed BLOB NOT NULL, PRIMARY KEY(group_id, user_id))"
    )

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
  }
  private var cachedKey: ByteArray? = null

  @Synchronized fun save(items: List<StoredTemplate>) {
    val key = dataKey()
    val db = helper.writableDatabase
    db.beginTransaction()
    try {
      for (t in items) {
        val plain = ByteBuffer.allocate(4 + t.template.data.size).putInt(t.template.dims).put(t.template.data).array()
        val row = ContentValues().apply {
          put("group_id", t.groupId)
          put("user_id", t.userId)
          put("model_id", t.modelId)
          put("created_at", t.createdAt)
          put("sealed", Aes.encrypt(key, plain, aad(t.groupId, t.userId, t.modelId)))
        }
        db.insertWithOnConflict("templates", null, row, SQLiteDatabase.CONFLICT_REPLACE).let {
          if (it < 0) throw IOException("Could not save template")
        }
      }
      db.setTransactionSuccessful()
    } finally {
      db.endTransaction()
    }
  }

  @Synchronized fun loadAll(): List<StoredTemplate> {
    val out = ArrayList<StoredTemplate>()
    helper.readableDatabase.rawQuery("SELECT group_id, user_id, model_id, created_at, sealed FROM templates", null).use { c ->
      if (c.count == 0) return out
      val key = dataKey(mustExist = true)
      while (c.moveToNext()) {
        val group = c.getString(0); val user = c.getString(1); val model = c.getString(2)
        val plain = try {
          ByteBuffer.wrap(Aes.decrypt(key, c.getBlob(4), aad(group, user, model)))
        } catch (e: GeneralSecurityException) {
          throw KeyLostException(e)
        }
        val dims = plain.int
        out.add(StoredTemplate(group, user, model, c.getLong(3), Template(dims, ByteArray(plain.remaining()).also { plain.get(it) })))
      }
    }
    return out
  }

  /** User id, group and enrolment time, without decrypting anything. */
  @Synchronized fun list(groupId: String?, modelId: String): List<Triple<String, String, Long>> {
    val out = ArrayList<Triple<String, String, Long>>()
    val where = if (groupId == null) "" else " AND group_id = ?"
    val args = if (groupId == null) arrayOf(modelId) else arrayOf(modelId, groupId)
    helper.readableDatabase.rawQuery(
      "SELECT user_id, group_id, created_at FROM templates WHERE model_id = ?$where ORDER BY group_id, user_id", args
    ).use { while (it.moveToNext()) out.add(Triple(it.getString(0), it.getString(1), it.getLong(2))) }
    return out
  }

  @Synchronized fun delete(groupId: String, userId: String): Boolean =
    helper.writableDatabase.delete("templates", "group_id = ? AND user_id = ?", arrayOf(groupId, userId)) > 0

  /** Removes every template and both keys, so leftover disk data cannot be decrypted. */
  @Synchronized fun clear() {
    helper.writableDatabase.delete("templates", null, null)
    cachedKey = null
    keyFile.delete()
    KeyStore.getInstance(PROVIDER).apply { load(null) }.deleteEntry(ALIAS)
  }

  @Synchronized override fun close() {
    cachedKey?.fill(0)
    cachedKey = null
    helper.close()
  }

  private fun aad(group: String, user: String, model: String) = "$group\u0000$user\u0000$model".toByteArray()

  private fun dataKey(mustExist: Boolean = false): ByteArray {
    cachedKey?.let { return it }
    val key = if (keyFile.exists()) unwrap(keyFile.readBytes())
    else {
      if (mustExist || hasRows()) throw KeyLostException(null)
      Aes.randomBytes(32).also { fresh ->
        val tmp = File(dir, "data.key.tmp")
        tmp.writeBytes(wrap(fresh))
        if (!tmp.renameTo(keyFile)) throw IOException("Could not save encryption key")
      }
    }
    cachedKey = key
    return key
  }

  private fun hasRows() =
    helper.readableDatabase.rawQuery("SELECT 1 FROM templates LIMIT 1", null).use { it.moveToFirst() }

  private fun keystoreKey(create: Boolean): SecretKey {
    val ks = KeyStore.getInstance(PROVIDER).apply { load(null) }
    (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
    if (!create) throw KeyLostException(null)
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
      init(
        KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
          .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
          .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
          .setKeySize(256)
          .build()
      )
      generateKey()
    }
  }

  private fun wrap(key: ByteArray): ByteArray = Cipher.getInstance(TRANSFORM).run {
    init(Cipher.ENCRYPT_MODE, keystoreKey(create = true))
    iv + doFinal(key)
  }

  private fun unwrap(sealed: ByteArray): ByteArray = try {
    Cipher.getInstance(TRANSFORM).run {
      init(Cipher.DECRYPT_MODE, keystoreKey(create = false), GCMParameterSpec(128, sealed, 0, 12))
      doFinal(sealed, 12, sealed.size - 12)
    }
  } catch (e: GeneralSecurityException) {
    throw KeyLostException(e)
  } catch (e: IllegalArgumentException) {
    throw KeyLostException(e)
  }

  private companion object {
    const val PROVIDER = "AndroidKeyStore"
    const val ALIAS = "com.faceedge.templates"
    const val TRANSFORM = "AES/GCM/NoPadding"
  }
}
