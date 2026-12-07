package io.github.alalkipgen.autoflow.core.hash

import io.github.alalkipgen.autoflow.core.model.GlobalStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class Sha256Test {
    @Test
    fun nistVectors() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Sha256.hex(ByteArray(0)))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Sha256.hex("abc".encodeToByteArray()))
        assertEquals(
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            Sha256.hex("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".encodeToByteArray()),
        )
        assertEquals(
            "cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0",
            Sha256.hex(ByteArray(1_000_000) { 'a'.code.toByte() }),
        )
    }

    /** Bytes given a part at a time hash as the same bytes at once, at every block edge. */
    @Test
    fun partsHashAsTheWhole() {
        for (size in listOf(0, 1, 55, 56, 57, 63, 64, 65, 119, 120, 127, 128, 129, 1_000)) {
            val bytes = ByteArray(size) { (it * 7 + 3).toByte() }
            val whole = Sha256.hex(bytes)
            for (part in listOf(1, 3, 63, 64, 65, 200)) {
                val h = Sha256.Hasher()
                var at = 0
                while (at < size) { val to = minOf(size, at + part); h.update(bytes.copyOfRange(at, to)); at = to }
                assertEquals(whole, h.digest().toHexString(), "size $size in parts of $part")
            }
            val offset = Sha256.Hasher().apply { update(byteArrayOf(9) + bytes + byteArrayOf(9), 1, size + 1) }
            assertEquals(whole, offset.digest().toHexString(), "a range of a larger array")
        }
    }

    @Test
    fun styleHashIgnoresHashFieldAndTracksContent() {
        val style = GlobalStyle(visual = "35mm film", palette = "teal")
        val h = style.computeHash()
        assertTrue(Regex("gs_[0-9a-f]{12}").matches(h))
        assertEquals(h, style.copy(hash = "gs_stale").computeHash())
        assertNotEquals(h, style.copy(palette = "amber").computeHash())
        // Field boundaries matter: moving text between fields changes the hash.
        assertNotEquals(GlobalStyle(visual = "ab").computeHash(), GlobalStyle(visual = "a", palette = "b").computeHash())
    }
}
