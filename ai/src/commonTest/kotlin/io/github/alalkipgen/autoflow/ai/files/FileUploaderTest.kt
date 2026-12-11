package io.github.alalkipgen.autoflow.ai.files

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.config.WatchModels
import io.github.alalkipgen.autoflow.ai.fake.FakeFiles
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

class FileUploaderTest {
    private val chunk = WatchModels.CHUNK_UNIT
    private val settings = WatchModels(chunkBytes = chunk, pollSeconds = 5, activeTimeoutSeconds = 30)
    private val fs = InMemoryFileSystem()
    private val video = ByteArray((chunk * 4 + 1000).toInt()) { (it % 251).toByte() }
    private val state = "/p/.cache/watch/upload.json"
    private var clock = 1_000_000L

    init {
        fs.createDirectories("/p/.cache/watch")
        fs.writeDurably("/p/.cache/watch/proxy.mp4", video)
    }

    private fun uploader(files: FakeFiles) = FileUploader(files, fs, settings) { clock }

    private suspend fun FileUploader.ensure(key: String = "9-60000") = ensure("/p/.cache/watch/proxy.mp4", key, "video/mp4", state)

    private fun saved() = Json.decodeFromString(UploadState.serializer(), fs.read(state).decodeToString())

    @Test
    fun aWaitShorterThanOnePollStillLooksOnce() = runTest {
        // A downloaded config with a 10 s wait and a 60 s poll gave up before its first look.
        val safe = WatchModels(chunkBytes = chunk, activeTimeoutSeconds = 10, pollSeconds = 60).safe()
        assertEquals(60, safe.activeTimeoutSeconds)
        val files = FakeFiles(now = { clock }, processingChecks = 0)
        val file = assertIs<AiResult.Ok<RemoteFile>>(FileUploader(files, fs, WatchModels(chunkBytes = chunk, activeTimeoutSeconds = 10, pollSeconds = 60)) { clock }
            .ensure()).value
        assertEquals(FileState.ACTIVE, file.state)
    }

    @Test
    fun aVideoGoneBeforeItsUploadIsAFailureNotAnException() = runTest {
        val r = assertIs<AiResult.Failed>(uploader(FakeFiles(now = { clock })).ensure("/p/.cache/watch/gone.mp4", "9-60000", "video/mp4", state))
        assertEquals("file_io", r.code)
        fs.writeDurably(state, "{".encodeToByteArray())
        assertIs<AiResult.Ok<Unit>>(uploader(FakeFiles(now = { clock })).release(state), "an unreadable state is nothing to release")
    }

    @Test
    fun uploadsInChunksWaitsUntilActiveAndThenReusesTheFile() = runTest {
        val files = FakeFiles(now = { clock }, processingChecks = 2)
        val progress = mutableListOf<Double>()
        val file = assertIs<AiResult.Ok<RemoteFile>>(uploader(files).ensure("/p/.cache/watch/proxy.mp4", "9-60000", "video/mp4", state) { progress += it }).value
        assertEquals(FileState.ACTIVE, file.state)
        assertEquals(listOf("start", "send@0", "send@$chunk", "send@${2 * chunk}", "send@${3 * chunk}", "send@${4 * chunk}", "get", "get", "get"), files.calls)
        assertContentEquals(video, files.contents.getValue(file.name))
        assertEquals(1.0, progress.last())
        assertEquals(5, progress.size)
        assertEquals(file, saved().file)
        assertNull(saved().sessionUrl)
        files.calls.clear()
        assertEquals(file, assertIs<AiResult.Ok<RemoteFile>>(uploader(files).ensure()).value)
        assertEquals(listOf("get"), files.calls, "a live file is only checked, not uploaded again")
    }

    /** Gemini keys: the upload belongs to the key that made it; another key deletes it with its own key and uploads again. */
    @Test
    fun anUploadStaysWithItsKeyAndAnotherKeyUploadsAgain() = runTest {
        val files = FakeFiles(now = { clock })
        val pins = mutableListOf<Int?>()
        val store = object : FileStore by files {
            override suspend fun delete(name: String): AiResult<Unit> {
                pins += kotlin.coroutines.coroutineContext[io.github.alalkipgen.autoflow.ai.retry.PinnedKey]?.slot
                return files.delete(name)
            }
        }
        val up = FileUploader(store, fs, settings) { clock }
        val first = assertIs<AiResult.Ok<RemoteFile>>(up.ensure("/p/.cache/watch/proxy.mp4", "9-60000", "video/mp4", state, keySlot = 1)).value
        assertEquals(1, saved().keySlot)
        assertEquals(1, up.keySlot(state))
        files.calls.clear()
        val second = assertIs<AiResult.Ok<RemoteFile>>(up.ensure("/p/.cache/watch/proxy.mp4", "9-60000", "video/mp4", state, keySlot = 2)).value
        assertEquals("delete", files.calls.first())
        assertEquals("start", files.calls[1], "key 2 cannot read key 1's file, so it uploads its own")
        assertEquals(FileState.ACTIVE, second.state)
        assertEquals(listOf<Int?>(1), pins, "key 1's copy is deleted with key 1")
        assertEquals(2, saved().keySlot)
        assertIs<AiResult.Ok<Unit>>(up.release(state))
        assertEquals(listOf<Int?>(1, 2), pins, "the run's end deletes with the key that uploaded")
        // A state written before several keys is key 1's.
        fs.writeDurably(state, Json.encodeToString(UploadState.serializer(), saved().copy(keySlot = null, file = first)).encodeToByteArray())
        assertEquals(1, up.keySlot(state))
    }

    @Test
    fun anInterruptedUploadResumesFromWhatTheServiceHas() = runTest {
        val files = FakeFiles(now = { clock }, failSends = 4, failAfterChunks = 2)
        val first = uploader(files).ensure()
        assertEquals("network", assertIs<AiResult.Failed>(first).code)
        assertEquals(2 * chunk, saved().sentBytes)
        assertTrue(saved().sessionUrl != null, "the open upload is kept")
        files.calls.clear()
        val file = assertIs<AiResult.Ok<RemoteFile>>(uploader(files).ensure()).value // a new run (the app was restarted)
        assertEquals(listOf("query", "send@${2 * chunk}", "send@${3 * chunk}", "send@${4 * chunk}", "get"), files.calls)
        assertContentEquals(video, files.contents.getValue(file.name))
    }

    /** `upload.json` comes from the project folder: an address or name the store would not hand out is never called. */
    @Test
    fun aSavedAddressOrNameTheStoreWouldNotGiveIsNeverCalled() = runTest {
        val files = FakeFiles(now = { clock }, failSends = 4, failAfterChunks = 2)
        uploader(files).ensure()
        assertTrue(saved().sessionUrl != null)
        val strict = object : FileStore by files {
            override fun isUploadUrl(url: String) = false
            override fun isFileName(name: String) = false
        }
        files.calls.clear()
        assertIs<AiResult.Ok<RemoteFile>>(FileUploader(strict, fs, settings) { clock }.ensure())
        assertEquals(listOf("start", "send@0"), files.calls.take(2), "no query to a foreign address; the upload starts again")
        files.calls.clear()
        assertIs<AiResult.Ok<RemoteFile>>(FileUploader(strict, fs, settings) { clock }.ensure())
        assertEquals("start", files.calls.first(), "no get of a foreign name")
        files.calls.clear()
        assertEquals(AiResult.Ok(Unit), FileUploader(strict, fs, settings) { clock }.release(state))
        assertEquals(emptyList(), files.calls, "no delete of a foreign name")
    }

    @Test
    fun aBrokenChunkIsSentAgainAfterAskingWhatArrived() = runTest {
        val files = FakeFiles(now = { clock }, failSends = 1, failAfterChunks = 1)
        val file = assertIs<AiResult.Ok<RemoteFile>>(uploader(files).ensure()).value
        assertEquals(listOf("start", "send@0", "send@$chunk", "query", "send@$chunk"), files.calls.take(5))
        assertContentEquals(video, files.contents.getValue(file.name))
    }

    @Test
    fun aLiveFileFoundAgainIsNotWrittenAgain() = runTest {
        val files = FakeFiles(now = { clock })
        assertIs<AiResult.Ok<RemoteFile>>(uploader(files).ensure())
        val before = fs.read(state)
        var writes = 0
        fs.failWhen = { op, path -> if (op == "move" && path == "$state.tmp") writes++; false }
        repeat(3) { assertIs<AiResult.Ok<RemoteFile>>(uploader(files).ensure()) }
        assertEquals(0, writes, "each Watch window finds the same file: nothing to save")
        assertContentEquals(before, fs.read(state))
        fs.failWhen = { _, _ -> false }
    }

    @Test
    fun aRefusedKeyOrAKeyWithoutTheRightEndsTheUploadAtOnce() = runTest {
        for (code in listOf("invalid_api_key", "permission_denied")) {
            val files = FakeFiles(now = { clock })
            val store = object : FileStore by files {
                override suspend fun send(url: String, offset: Long, bytes: ByteArray, last: Boolean): AiResult<RemoteFile?> {
                    files.calls += "send@$offset"
                    return AiResult.Failed(code, "no")
                }
            }
            val started = testScheduler.currentTime
            assertEquals(code, assertIs<AiResult.Failed>(FileUploader(store, fs, settings) { clock }.ensure()).code)
            assertEquals(listOf("start", "send@0"), files.calls, "$code: no asking again")
            assertEquals(started, testScheduler.currentTime, "$code: no wait")
            fs.deleteFile(state)
        }
    }

    @Test
    fun aBadRequestAtTheServicesOffsetIsNotSentAgainButAWrongOffsetResumes() = runTest {
        val files = FakeFiles(now = { clock })
        val bad = object : FileStore by files {
            override suspend fun send(url: String, offset: Long, bytes: ByteArray, last: Boolean): AiResult<RemoteFile?> {
                files.calls += "send@$offset"
                return AiResult.Failed("bad_request", "Request contains an invalid argument")
            }
        }
        assertEquals("bad_request", assertIs<AiResult.Failed>(FileUploader(bad, fs, settings) { clock }.ensure()).code)
        assertEquals(listOf("start", "send@0", "query"), files.calls, "the service has what we had: the request itself is wrong")
        fs.deleteFile(state)
        // A 400 while the service holds more than we sent (the chunk arrived after all) goes on from the service's count.
        val fake = FakeFiles(now = { clock })
        var once = true
        var failedAt = -1L
        var resumedAt = -1L
        val ahead = object : FileStore by fake {
            override suspend fun send(url: String, offset: Long, bytes: ByteArray, last: Boolean): AiResult<RemoteFile?> {
                val r = fake.send(url, offset, bytes, last)
                if (offset == chunk && once) {
                    once = false
                    failedAt = testScheduler.currentTime
                    return AiResult.Failed("bad_request", "Offset")
                }
                if (failedAt >= 0 && resumedAt < 0) resumedAt = testScheduler.currentTime
                return r
            }
        }
        val file = assertIs<AiResult.Ok<RemoteFile>>(FileUploader(ahead, fs, settings) { clock }.ensure()).value
        assertContentEquals(video, fake.contents.getValue(file.name))
        assertEquals(listOf("start", "send@0", "send@$chunk", "query", "send@${2 * chunk}"), fake.calls.take(5))
        assertEquals(failedAt, resumedAt, "a 400 is asked about at once, without the 2 s wait")
    }

    @Test
    fun aGoneSessionStartsAgain() = runTest {
        val files = FakeFiles(now = { clock }, failSends = 4, failAfterChunks = 1)
        uploader(files).ensure()
        files.dropSessions()
        files.calls.clear()
        assertIs<AiResult.Ok<RemoteFile>>(uploader(files).ensure())
        assertEquals(listOf("query", "start", "send@0"), files.calls.take(3))
    }

    @Test
    fun aFileNearItsExpiryOrGoneFromTheServiceIsUploadedAgain() = runTest {
        val files = FakeFiles(now = { clock })
        val first = assertIs<AiResult.Ok<RemoteFile>>(uploader(files).ensure()).value
        clock = first.expiresAtMs!! - 30 * 60_000L // inside the 60-minute margin
        files.calls.clear()
        val second = assertIs<AiResult.Ok<RemoteFile>>(uploader(files).ensure()).value
        assertEquals("start", files.calls.first(), "no get: an expiring copy is not used")
        assertTrue(second.name != first.name)
        files.drop(second.name)
        files.calls.clear()
        assertIs<AiResult.Ok<RemoteFile>>(uploader(files).ensure())
        assertEquals(listOf("get", "start"), files.calls.take(2))
    }

    @Test
    fun anotherSourceIgnoresTheSavedState() = runTest {
        val files = FakeFiles(now = { clock })
        uploader(files).ensure("a")
        files.calls.clear()
        uploader(files).ensure("b")
        assertEquals("start", files.calls.first())
        assertEquals("b", saved().sourceKey)
    }

    @Test
    fun aFailedOrSlowFileIsReported() = runTest {
        val failed = uploader(FakeFiles(now = { clock }, failProcessing = true)).ensure()
        assertEquals("file_failed", assertIs<AiResult.Failed>(failed).code)
        assertTrue("Unsupported video" in failed.msg)
        assertNull(saved().file, "a file the service cannot read is forgotten")
        val slow = FakeFiles(now = { clock }, processingChecks = 100)
        assertEquals("file_not_ready", assertIs<AiResult.Failed>(uploader(slow).ensure()).code)
        assertEquals(6, slow.calls.count { it == "get" }, "30 s at one check every 5 s")
        slow.processingChecks = 0
        slow.calls.clear()
        assertIs<AiResult.Ok<RemoteFile>>(uploader(slow).ensure())
        assertEquals(listOf("get"), slow.calls, "the next run goes on waiting instead of uploading again")
    }

    @Test
    fun releaseDeletesTheFileAndForgetsIt() = runTest {
        val files = FakeFiles(now = { clock })
        val file = assertIs<AiResult.Ok<RemoteFile>>(uploader(files).ensure()).value
        assertEquals(AiResult.Ok(Unit), uploader(files).release(state))
        assertEquals("delete", files.calls.last())
        assertNull(saved().file)
        files.calls.clear()
        assertEquals(AiResult.Ok(Unit), uploader(files).release(state))
        assertEquals(emptyList(), files.calls, "nothing named, nothing deleted")
        assertIs<AiResult.Ok<RemoteFile?>>(files.get(file.name)).also { assertNull(it.value) }
    }

    @Test
    fun settingsAreKeptSafe() {
        assertEquals(chunk, WatchModels(chunkBytes = 1).safe().chunkBytes)
        assertEquals(3 * chunk, WatchModels(chunkBytes = 3 * chunk + 5).safe().chunkBytes)
        assertEquals(64L * 1024 * 1024, WatchModels(chunkBytes = Long.MAX_VALUE).safe().chunkBytes)
        assertEquals(1, WatchModels(pollSeconds = 0).safe().pollSeconds)
        assertEquals(66, WatchModels().frameTokens)
        assertEquals(258, WatchModels(mediaResolution = "OTHER").frameTokens)
    }
}
