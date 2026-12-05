package io.github.beaverdamdemo.dieselobd.debug

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * In-memory capture for the diagnostic report, independent of the on-screen terminal
 * (which the user can clear and which only logs polling traffic on request).
 *
 * - [events]: connection lifecycle, errors, reconnects, recording start/stop.
 * - setup traffic: every adapter command + reply from "connect" until "connected"
 *   (ELM init, protocol search, PID scan) – the most useful part on a first test.
 * - recent traffic: rolling window of the latest commands while polling.
 */
object DebugLog {
    private const val MAX_EVENTS = 300
    private const val MAX_SETUP_LINES = 2_000
    private const val MAX_RECENT_LINES = 400

    private val lock = Any()
    private val events = ArrayDeque<String>()
    private val setup = ArrayList<String>()
    private val recent = ArrayDeque<String>()
    private var capturingSetup = false

    /** Result of the last BMW engine link test: verdict followed by the full exchange. */
    @Volatile var bmwTest: String? = null

    /** Result of the last BMW module scan: summary followed by the full exchange. */
    @Volatile var bmwModules: String? = null

    private fun now(): String = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())

    fun event(text: String) = synchronized(lock) {
        events.addLast("${now()}  $text")
        while (events.size > MAX_EVENTS) events.removeFirst()
    }

    /** Called when a connection attempt starts: setup traffic is captured until [setupDone]. */
    fun startSetup() = synchronized(lock) {
        setup.clear()
        capturingSetup = true
    }

    fun setupDone() = synchronized(lock) { capturingSetup = false }

    fun traffic(cmd: String, resp: List<String>) = synchronized(lock) {
        val line = "${now()}  > $cmd  →  ${if (resp.isEmpty()) "(empty)" else resp.joinToString(" | ")}"
        if (capturingSetup && setup.size < MAX_SETUP_LINES) setup.add(line)
        recent.addLast(line)
        while (recent.size > MAX_RECENT_LINES) recent.removeFirst()
    }

    fun events(): List<String> = synchronized(lock) { events.toList() }
    fun setupTraffic(): List<String> = synchronized(lock) { setup.toList() }
    fun recentTraffic(): List<String> = synchronized(lock) { recent.toList() }
}
