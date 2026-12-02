package io.github.ezn24.droidcar.util

import android.content.Context
import java.io.PrintWriter
import java.io.StringWriter
import java.util.concurrent.atomic.AtomicInteger

/** Opt-in RFCOMM/iAP2 transport diagnostics. It never logs packet payloads or credentials. */
object Iap2Diagnostics {
    private const val PREFS_NAME = "settings"
    private const val KEY_ENABLED = "iap2_diagnostics_enabled"
    private const val DEFAULT_ENABLED = true
    private val attemptCounter = AtomicInteger(0)

    @Volatile
    var enabled: Boolean = DEFAULT_ENABLED
        private set

    fun initialize(context: Context) {
        enabled =
            context
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_ENABLED, DEFAULT_ENABLED)
    }

    fun setEnabled(
        context: Context,
        value: Boolean,
    ) {
        enabled = value
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, value)
            .apply()
    }

    fun beginAttempt(): Int = attemptCounter.incrementAndGet()

    fun stage(
        log: (String) -> Unit,
        stage: String,
        outcome: String,
    ) {
        if (!enabled) return
        log(
            "IAP2-DIAG timestampMs=${System.currentTimeMillis()} thread=${Thread.currentThread().name} " +
                "event=stage stage=$stage outcome=$outcome",
        )
    }

    fun record(
        log: (String) -> Unit,
        attemptId: Int,
        startedElapsedMs: Long,
        event: String,
    ) {
        if (!enabled) return
        val nowElapsed = System.nanoTime() / 1_000_000L
        log(
            "IAP2-DIAG attempt=$attemptId timestampMs=${System.currentTimeMillis()} " +
                "elapsedMs=${nowElapsed - startedElapsedMs} thread=${Thread.currentThread().name} $event",
        )
    }

    fun recordFailure(
        log: (String) -> Unit,
        attemptId: Int,
        startedElapsedMs: Long,
        stage: String,
        error: Throwable,
    ) {
        record(
            log,
            attemptId,
            startedElapsedMs,
            "event=failure stage=$stage exception=${error.javaClass.name} message=${error.message ?: "(none)"}",
        )
        if (enabled) {
            val stack = StringWriter()
            error.printStackTrace(PrintWriter(stack))
            log(stack.toString())
        }
    }
}
