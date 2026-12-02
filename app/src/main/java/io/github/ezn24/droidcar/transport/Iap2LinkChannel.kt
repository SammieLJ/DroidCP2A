package io.github.ezn24.droidcar.transport

import io.github.ezn24.droidcar.bt.AdapterMode
import io.github.ezn24.droidcar.iap2.Iap2LinkEngine
import io.github.ezn24.droidcar.util.Iap2Diagnostics
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Link channel: one reader thread plus one pacer thread drive an [Iap2LinkEngine] and expose
 * blocking sendControl/recvControl and awaitReady to the session layer.
 */
class Iap2LinkChannel(
    private val stream: DuplexStream,
    name: String = "iap2-link",
    /**
     * Wireless CarPlay adapter (smartBox) link: responder that waits for the box's opening and
     * echoes its SYN (see [Iap2LinkEngine.adapterResponder]). Decided once at construction.
     */
    val adapterMode: Boolean = AdapterMode.active,
    /**
     * Car Bluetooth link: random initial sequence plus renegotiation on the peer's marker (see
     * [Iap2LinkEngine]). Defaults to false so unit tests and replays keep the fixed sequence 99;
     */
    private val carLink: Boolean = false,
    private val log: (String) -> Unit = {},
    private val attemptId: Int = 0,
    private val attemptStartedElapsedMs: Long = elapsedRealtimeMs(),
) : Closeable {
    private val engine =
        Iap2LinkEngine(
            initialSequence =
                if (carLink && !adapterMode) {
                    Iap2LinkEngine.randomInitialSequence()
                } else {
                    Iap2LinkEngine.DEFAULT_INITIAL_SEQUENCE
                },
        ).apply {
            adapterResponder = adapterMode
            renegotiateOnPeerMarker = carLink && !adapterMode
        }
    private val lock = Object()
    private val controls = LinkedBlockingQueue<ByteArray?>()
    private val readyLatch = CountDownLatch(1)

    @Volatile
    private var terminated = false
    private var readySignalled = false

    /** Per-frame summary log budget (per direction per connection). */
    private var rxFrameLogs = 0
    private var txFrameLogs = 0

    val isAlive: Boolean get() = !terminated

    init {
        engine.onPeerSynchronizationAdopted = { sync ->
            log(
                "LINK: adopted peer session table maxOutgoing=${sync.maxOutgoing} maxLen=${sync.maxLength} " +
                    "sessions=" + sync.sessions.joinToString { "${it.id}/k${it.kind}/v${it.version}" },
            )
        }
        engine.onUnknownSessionData = { sessionId, size ->
            log("LINK: dropped data frame for unknown session $sessionId ($size bytes)")
        }
        engine.onAdapterEvent = { line -> log("ADAPTER: link $line") }
        engine.onPeerRenegotiation = { line -> log("LINK: $line") }
        engine.onFrameReceived = { control, sequence, ack, sessionId, size ->
            if (rxFrameLogs < FRAME_LOG_LIMIT) {
                rxFrameLogs++
                diag(
                    "event=link_packet direction=rx type=0x${"%02x".format(control)} seq=$sequence ack=$ack " +
                        "session=$sessionId len=$size state=${engine.state}",
                )
            }
        }
        engine.onFrameSent = { control, sequence, ack, sessionId, size ->
            if (txFrameLogs < FRAME_LOG_LIMIT) {
                txFrameLogs++
                diag(
                    "event=link_packet direction=tx type=0x${"%02x".format(control)} seq=$sequence ack=$ack " +
                        "session=$sessionId len=$size state=${engine.state}",
                )
            }
        }
        Thread({ runReader() }, "$name-reader").apply {
            isDaemon = true
            start()
        }
        Thread({ runPacer() }, "$name-pacer").apply {
            isDaemon = true
            start()
        }
    }

    /** Waits for link negotiation to finish (session 10 writable). */
    fun awaitReady(timeoutMillis: Long): Boolean {
        val reached = readyLatch.await(timeoutMillis, TimeUnit.MILLISECONDS)
        val state = synchronized(lock) { engine.state }
        if (!reached) {
            diag("event=state state=LINK_NEGOTIATION_TIMEOUT timeoutMs=$timeoutMillis engine=$state")
            return false
        }
        if (terminated) {
            diag("event=state state=LINK_FAILED engine=$state")
            return false
        }
        diag("event=state state=LINK_ESTABLISHED engine=$state")
        return true
    }

    /** Max control payload negotiated by the peer (header and checksum already subtracted); null before negotiation. */
    fun peerMaxControlPayload(): Int? = synchronized(lock) { engine.peerSynchronization?.maxLength?.minus(Iap2LinkEngine.HEADER_BYTES + 1) }

    /** Queues one complete control payload; returns false if the link is dead. When the window is full it backs up internally and is sent as ACKs arrive. */
    fun sendControl(
        bytes: ByteArray,
        awaitAck: Boolean = true,
    ): Boolean {
        synchronized(lock) {
            if (terminated) return false
            val accepted = engine.sendControl(bytes, nowMillis(), awaitAck)
            drainOutputLocked()
            return accepted
        }
    }

    /** Queues one file-transfer datagram (now-playing artwork); false if the link is dead or has no such session. */
    fun sendFileTransfer(bytes: ByteArray): Boolean {
        synchronized(lock) {
            if (terminated) return false
            val accepted = engine.sendFileTransfer(bytes, nowMillis())
            drainOutputLocked()
            return accepted
        }
    }

    /** Largest file-transfer datagram one link packet can carry. */
    fun maxFileTransferDatagram(): Int = synchronized(lock) { engine.maxSessionPayload() }

    /**
     * Head-unit datagrams on the file-transfer session. Called on the link reader thread with the channel lock held:
     * the handler must not block or send synchronously (post the work elsewhere).
     */
    fun setFileTransferHandler(handler: ((ByteArray) -> Unit)?) {
        synchronized(lock) { engine.onFileTransferData = handler }
    }

    /** Takes the next control payload; returns null on timeout or link end. */
    fun recvControl(timeoutMillis: Long): ByteArray? {
        if (timeoutMillis == 0L && terminated && controls.isEmpty()) return null
        val polled =
            try {
                controls.poll(timeoutMillis, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return null
            }
        return if (polled === null || polled === POISON) null else polled
    }

    override fun close() {
        finish("local_channel_close")
    }

    // ---- internals ----

    private fun runReader() {
        try {
            diag("event=state state=LINK_INITIALIZATION adapterMode=$adapterMode")
            if (adapterMode) {
                log("ADAPTER: link in responder mode - waiting for the adapter's detect marker (no own SYN)")
            } else if (carLink) {
                synchronized(lock) {
                    val previous = engine.state
                    engine.startCarLinkProbe(nowMillis())
                    logStateTransition(previous, engine.state, "car_link_probe_start")
                    diag("event=state state=LINK_WAITING_FOR_PEER_DETECT retryMs=200")
                    drainOutputLocked()
                }
            } else {
                synchronized(lock) {
                    val previous = engine.state
                    engine.start(nowMillis())
                    logStateTransition(previous, engine.state, "reader_start")
                    drainOutputLocked()
                }
            }
            var responderStarted = false
            val buffer = ByteArray(4096)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) {
                    val reason =
                        if (terminated) {
                            "reader_eof_after_local_close"
                        } else {
                            "reader_eof_remote_or_transport"
                        }
                    diag("event=rx_eof classification=$reason")
                    finish(reason)
                    return
                }
                if (count == 0) continue
                diag("event=rx_bytes count=$count")
                synchronized(lock) {
                    if (terminated) return
                    if (adapterMode && !responderStarted) {
                        // Reference (bluetooth.rs): start the link on the box's first bytes, answering
                        // its detect marker with ours (re-sent each 1 s until its SYN arrives).
                        responderStarted = true
                        val marker = buffer.copyOf(count).startsWith(Iap2LinkEngine.MARKER)
                        log(
                            "ADAPTER: rx ${if (marker) "detect marker" else "first ${count}B (no marker)"} - " +
                                "tx detect marker, waiting for the adapter's SYN",
                        )
                        val previous = engine.state
                        engine.startResponder(nowMillis())
                        logStateTransition(previous, engine.state, "adapter_responder_start")
                    }
                    val previous = engine.state
                    engine.feed(buffer.copyOf(count), nowMillis())
                    processEventsLocked()
                    drainOutputLocked()
                    signalReadyLocked()
                    logStateTransition(previous, engine.state, "reader_rx")
                }
            }
        } catch (error: IOException) {
            if (terminated) {
                diag("event=reader_exit_after_local_close exception=${error.javaClass.simpleName}")
            } else {
                Iap2Diagnostics.recordFailure(log, attemptId, attemptStartedElapsedMs, "socket_read_remote_or_transport", error)
                finish("reader_io_exception_remote_or_transport", error)
            }
        } catch (error: RuntimeException) {
            Iap2Diagnostics.recordFailure(log, attemptId, attemptStartedElapsedMs, "reader_processing", error)
            finish("reader_processing_exception", error)
        }
    }

    private fun runPacer() {
        while (!terminated) {
            val deadline: Long?
            synchronized(lock) {
                if (terminated) return
                val previous = engine.state
                engine.advanceTime(nowMillis())
                processEventsLocked()
                drainOutputLocked()
                signalReadyLocked()
                logStateTransition(previous, engine.state, "pacer")
                deadline = engine.nextDeadlineMillis()
                if (deadline == null) {
                    try {
                        lock.wait(PACER_POLL_MILLIS)
                    } catch (_: InterruptedException) {
                        return
                    }
                }
            }
            if (deadline != null) {
                val sleep = (deadline - nowMillis()).coerceIn(1, PACER_POLL_MILLIS)
                try {
                    Thread.sleep(sleep)
                } catch (_: InterruptedException) {
                    return
                }
            }
        }
    }

    /** Call with the lock held: pulls engine events and moves output. */
    private fun processEventsLocked() {
        while (true) {
            when (val event = engine.pollEvent() ?: return) {
                is Iap2LinkEngine.Event.Control -> {
                    if (!controls.offer(event.bytes)) {
                        engine.feedEof()
                        return
                    }
                }

                is Iap2LinkEngine.Event.Dead -> {
                    val detail = event.reason ?: "engine ended"
                    finishLocked("engine_dead", IOException(detail))
                    signalReadyLocked()
                    return
                }
            }
        }
    }

    private fun drainOutputLocked() {
        val bytes = engine.takeOutput()
        if (bytes.isEmpty()) return
        try {
            stream.write(bytes)
            diag("event=tx_stream bytes=${bytes.size} result=success")
        } catch (error: IOException) {
            diag("event=tx_stream bytes=${bytes.size} result=failure")
            Iap2Diagnostics.recordFailure(log, attemptId, attemptStartedElapsedMs, "socket_write", error)
            finishLocked("writer_io_exception", error)
        }
        signalReadyLocked()
    }

    private fun signalReadyLocked() {
        if (!readySignalled && engine.state == Iap2LinkEngine.State.NORMAL) {
            readySignalled = true
            readyLatch.countDown()
        }
    }

    private fun finish(
        reason: String,
        failure: Throwable? = null,
    ) {
        synchronized(lock) { finishLocked(reason, failure) }
    }

    private fun finishLocked(
        reason: String,
        failure: Throwable? = null,
    ) {
        if (terminated) return
        terminated = true
        controls.offer(POISON) // sentinel: wakes a blocked receiver (LBQ does not accept null)
        readyLatch.countDown()
        lock.notifyAll()
        try {
            stream.close()
        } catch (error: IOException) {
            Iap2Diagnostics.recordFailure(log, attemptId, attemptStartedElapsedMs, "stream_close", error)
        }
        diag("event=socket_close origin=link_channel reason=$reason")
        if (failure != null) {
            log("LINK closed: $reason (${failure.javaClass.simpleName}: ${failure.message ?: "(no message)"})")
        } else {
            log("LINK closed: $reason")
        }
    }

    private fun nowMillis(): Long = elapsedRealtimeMs()

    private fun diag(message: String) {
        Iap2Diagnostics.record(log, attemptId, attemptStartedElapsedMs, message)
    }

    private fun logStateTransition(
        previous: Iap2LinkEngine.State,
        current: Iap2LinkEngine.State,
        source: String,
    ) {
        if (previous != current) {
            diag("event=state_transition from=$previous to=$current source=$source")
        }
    }

    private fun ByteArray.startsWith(prefix: ByteArray): Boolean = size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

    private companion object {
        fun elapsedRealtimeMs(): Long = System.nanoTime() / 1_000_000L

        const val PACER_POLL_MILLIS = 20L

        /** Per-frame summary log cap (per direction per connection). */
        const val FRAME_LOG_LIMIT = 40

        /** Link-termination sentinel; a real control payload contains at least one CSM frame, so it is never empty. */
        val POISON = ByteArray(0)
    }
}
