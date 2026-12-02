package io.github.ezn24.droidcar.transport

import io.github.ezn24.droidcar.iap2.Iap2LinkEngine
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class Iap2LinkChannelDiagnosticsTest {
    @Test
    fun carLinkSendsDetectBeforeAnySynchronizationPacket() {
        val stream = RecordingStream()
        val channel =
            Iap2LinkChannel(
                stream = stream,
                name = "car-link-probe",
                adapterMode = false,
                carLink = true,
            )

        try {
            val firstWrite = stream.writes.poll(2, TimeUnit.SECONDS)
            assertArrayEquals(Iap2LinkEngine.MARKER, firstWrite)
            assertTrue("No speculative SYN should be sent with the initial probe", stream.writes.isEmpty())
        } finally {
            channel.close()
        }
    }

    @Test
    fun writeFailureIncludesAttemptStageAndStackTraceWithoutDumpingPayload() {
        val stream = FailingWriteStream()
        val lines = CopyOnWriteArrayList<String>()
        Iap2LinkChannel(
            stream = stream,
            name = "failing-rfcomm",
            adapterMode = false,
            log = lines::add,
            attemptId = 42,
            attemptStartedElapsedMs = System.nanoTime() / 1_000_000L,
        )

        assertTrue("The failed write did not close the stream", stream.closed.await(2, TimeUnit.SECONDS))
        assertTrue(lines.any { "attempt=42" in it && "stage=socket_write" in it })
        assertTrue(lines.any { "java.io.IOException: Broken pipe" in it })
        assertTrue(lines.any { "event=tx_stream" in it && "result=failure" in it })
        assertTrue(lines.none { "RAW tx:" in it || "RAW rx:" in it })
    }

    private class FailingWriteStream : DuplexStream {
        val closed = CountDownLatch(1)

        override fun read(buffer: ByteArray): Int {
            closed.await()
            return -1
        }

        override fun write(bytes: ByteArray): Unit = throw IOException("Broken pipe")

        override fun close() {
            closed.countDown()
        }
    }

    private class RecordingStream : DuplexStream {
        val writes = LinkedBlockingQueue<ByteArray>()
        private val closed = CountDownLatch(1)

        override fun read(buffer: ByteArray): Int {
            closed.await()
            return -1
        }

        override fun write(bytes: ByteArray) {
            writes.offer(bytes.copyOf())
        }

        override fun close() {
            closed.countDown()
        }
    }
}
