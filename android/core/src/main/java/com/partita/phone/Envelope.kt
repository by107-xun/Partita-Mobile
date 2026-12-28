package com.partita.phone

import org.json.JSONObject
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object Envelope {
    private const val VERSION: Byte = 1
    private val rnd = SecureRandom()

    fun seal(key: ByteArray, phoneId: String, dir: Char, head: JSONObject, body: ByteArray? = null): ByteArray {
        val h = head.toString().toByteArray(Charsets.UTF_8)
        val plain = ByteBuffer.allocate(4 + h.size + (body?.size ?: 0)).putInt(h.size).put(h)
        if (body != null) plain.put(body)
        val nonce = ByteArray(12).also { rnd.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        c.updateAAD("SLP1$dir$phoneId".toByteArray(Charsets.UTF_8))
        val enc = c.doFinal(plain.array())
        return byteArrayOf(VERSION) + nonce + enc
    }

    fun open(key: ByteArray, phoneId: String, dir: Char, frame: ByteArray): Pair<JSONObject, ByteArray>? {
        if (frame.size < 1 + 12 + 16 + 4 || frame[0] != VERSION) return null
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, frame, 1, 12))
            c.updateAAD("SLP1$dir$phoneId".toByteArray(Charsets.UTF_8))
            val plain = c.doFinal(frame, 13, frame.size - 13)
            val hl = ByteBuffer.wrap(plain, 0, 4).int
            if (hl < 0 || 4 + hl > plain.size) return null
            val head = JSONObject(String(plain, 4, hl, Charsets.UTF_8))
            Pair(head, plain.copyOfRange(4 + hl, plain.size))
        } catch (e: Exception) {
            null
        }
    }
}
