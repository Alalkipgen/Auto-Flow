package io.github.alalkipgen.autoflow.platform

import java.nio.file.Files
import java.util.concurrent.CyclicBarrier
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals

/** Keys saved at the same moment, on the real file system: none is lost to another's read-change-write. */
class FileSecureStorageRaceTest {
    private object XorCipher : SecretCipher {
        override fun seal(plain: ByteArray) = ByteArray(plain.size) { (plain[it].toInt() xor 0x5A).toByte() }
        override fun open(sealed: ByteArray) = seal(sealed)
    }

    @Test
    fun twoKeysSavedAtOnceBothStay() {
        val dir = Files.createTempDirectory("af-secrets").toFile()
        try {
            val path = dir.resolve("secrets.bin").path.replace('\\', '/')
            val storage = FileSecureStorage(JvmFs(), path, XorCipher)
            val other = FileSecureStorage(JvmFs(), path, XorCipher)
            val rounds = 40
            val start = CyclicBarrier(2)
            val failures = java.util.Collections.synchronizedList(mutableListOf<PlatformResult<Unit>>())
            val a = thread { repeat(rounds) { start.await(); storage.put("a$it", "va$it").let { r -> if (r != PlatformResult.Ok(Unit)) failures += r } } }
            val b = thread { repeat(rounds) { start.await(); other.put("b$it", "vb$it").let { r -> if (r != PlatformResult.Ok(Unit)) failures += r } } }
            a.join(); b.join()
            assertEquals(emptyList(), failures)
            repeat(rounds) {
                assertEquals(PlatformResult.Ok("va$it"), storage.get("a$it"))
                assertEquals(PlatformResult.Ok("vb$it"), storage.get("b$it"))
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
