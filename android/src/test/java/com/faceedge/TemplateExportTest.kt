package com.faceedge

import com.faceedge.store.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.random.Random

class TemplateExportTest {
  private val item = StoredTemplate("site", "कर्मचारी-1", "m", 42, Template.from(List(5) { Fixtures.unit(Random(it)) }))

  @Test fun roundTrip() {
    val file = TemplateExport.seal(listOf(item), "correct horse", 1000)
    val back = TemplateExport.open(file, "correct horse").single()
    assertEquals(listOf(item.groupId, item.userId, item.modelId, item.createdAt), listOf(back.groupId, back.userId, back.modelId, back.createdAt))
    assertArrayEquals(item.template.data, back.template.data)
  }

  @Test fun rejectsWrongPassphraseTamperingAndJunk() {
    val file = TemplateExport.seal(listOf(item), "correct horse", 1000)
    assertThrows(IOException::class.java) { TemplateExport.open(file, "wrong horse") }
    val bad = file.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
    assertThrows(IOException::class.java) { TemplateExport.open(bad, "correct horse") }
    assertThrows(IOException::class.java) { TemplateExport.open(ByteArray(100), "correct horse") }
    assertThrows(IllegalArgumentException::class.java) { TemplateExport.seal(listOf(item), "short") }
  }

  @Test fun keyDerivationMatchesTheStandardImplementation() {
    val salt = ByteArray(16) { it.toByte() }
    val want = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec("password1".toCharArray(), salt, 500, 256)).encoded
    assertArrayEquals(want, TemplateExport.pbkdf2("password1", salt, 500))
  }
}
