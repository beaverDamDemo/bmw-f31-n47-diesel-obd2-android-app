package io.github.beaverdamdemo.dieselobd.obd

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

open class ObdException(message: String, cause: Throwable? = null) : Exception(message, cause)
class ObdDisconnectedException(message: String = "Connection lost", cause: Throwable? = null) :
    ObdException(message, cause)

/**
 * Talks the ELM327 text protocol over any [ObdTransport]:
 * send "010C\r", read until the '>' prompt, return the cleaned lines.
 *
 * All commands are serialized with a mutex, so the live polling loop and the
 * diagnostics screen can share one adapter safely.
 */
class Elm327(private val transport: ObdTransport) {

    private val rx = Channel<Char>(Channel.UNLIMITED)
    private val mutex = Mutex()
    private var readerJob: Job? = null

    /** Called for every command and its response; used by the raw terminal / debug log. */
    var trafficListener: ((command: String, response: List<String>) -> Unit)? = null

    var elmVersion: String = ""
        private set
    var protocolName: String = ""
        private set
    var isCan: Boolean = true
        private set

    /** PIDs the engine computer reports as supported. Empty = unknown (try everything). */
    var supportedPids: Set<Int> = emptySet()
        private set

    /**
     * When true, mode-01 requests are sent with a trailing "1" ("010C1"), which tells the ELM to
     * return as soon as one ECU answered instead of waiting for a timeout. Much faster on CAN.
     */
    var useResponseCount: Boolean = false
        private set

    /** Diesel or petrol, from 0101. Read during [initialize]. */
    var engineType: EngineType = EngineType.UNKNOWN
        private set

    /** Vehicle identification number (0902), or null if the car doesn't give it. */
    var vin: String? = null
        private set

    fun start(scope: CoroutineScope) {
        readerJob = scope.launch(Dispatchers.IO) {
            val buf = ByteArray(512)
            while (isActive) {
                val n = transport.read(buf)
                if (n < 0) break
                for (i in 0 until n) rx.trySend((buf[i].toInt() and 0xFF).toChar())
            }
            rx.close()
        }
    }

    fun close() {
        readerJob?.cancel()
        transport.close()
        rx.close()
    }

    /**
     * Sends one command and returns the response lines (without the prompt).
     * Throws [ObdDisconnectedException] if the link is gone, [ObdException] on timeout.
     */
    suspend fun send(command: String, timeoutMs: Long = 1500): List<String> = mutex.withLock {
        // Drop anything left over from a previous timed-out command.
        while (rx.tryReceive().isSuccess) { /* drain */ }

        try {
            withContext(Dispatchers.IO) { transport.write("$command\r".toByteArray(Charsets.US_ASCII)) }
        } catch (e: IOException) {
            throw ObdDisconnectedException(cause = e)
        }

        val sb = StringBuilder()
        val completed = try {
            withTimeoutOrNull(timeoutMs) {
                while (true) {
                    val c = rx.receive()
                    if (c == '>') break
                    sb.append(c)
                }
                true
            }
        } catch (e: ClosedReceiveChannelException) {
            throw ObdDisconnectedException(cause = e)
        }

        val lines = ObdParser.cleanLines(sb.toString(), command)
        trafficListener?.invoke(command, if (completed == null) lines + "<timeout>" else lines)
        if (completed == null) {
            // Give the adapter a moment to finish whatever it was doing, then discard it.
            delay(100)
            while (rx.tryReceive().isSuccess) { /* drain */ }
            throw ObdException("Timeout waiting for response to $command")
        }
        lines
    }

    /** Like [send] but returns null instead of throwing on a timeout (still throws on disconnect). */
    suspend fun sendOrNull(command: String, timeoutMs: Long = 1500): List<String>? = try {
        send(command, timeoutMs)
    } catch (e: ObdDisconnectedException) {
        throw e
    } catch (e: ObdException) {
        null
    }

    /**
     * Resets and configures the adapter, then finds the car's protocol.
     * The F31 (and most cars from ~2008, e.g. the 2012 Polo) use ISO 15765-4 CAN (11 bit, 500 kbaud), so that is tried first.
     */
    suspend fun initialize(status: (String) -> Unit) {
        status("Resetting adapter…")
        val reset = sendOrNull("ATZ", 4000) ?: sendOrNull("ATZ", 4000)
            ?: throw ObdException("Adapter does not respond to ATZ")
        elmVersion = reset.firstOrNull { it.contains("ELM", ignoreCase = true) } ?: reset.lastOrNull().orEmpty()

        for (cmd in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATAT1")) {
            sendOrNull(cmd, 1000)
        }

        status("Connecting to car (CAN 500k)…")
        sendOrNull("ATSP6", 1000)
        var probe = sendOrNull("0100", 5000)
        if (probe == null || ObdParser.parseMode01(probe, 0x00) == null) {
            status("Searching protocol (auto)… this can take 10 s")
            sendOrNull("ATSP0", 1000)
            probe = sendOrNull("0100", 15000)
        }
        if (probe == null || ObdParser.parseMode01(probe, 0x00) == null) {
            throw ObdException("Car does not answer. Is the ignition on? (${probe?.joinToString(" ") ?: "timeout"})")
        }

        val dpn = sendOrNull("ATDPN", 1000)?.firstOrNull().orEmpty().removePrefix("A")
        val protoNum = dpn.firstOrNull()?.digitToIntOrNull(16) ?: 6
        isCan = protoNum in 6..12
        protocolName = PROTOCOL_NAMES[protoNum] ?: "Protocol $dpn"

        status("Reading supported PIDs…")
        val supported = mutableSetOf<Int>()
        supported += ObdParser.parseSupported(probe, 0x00)
        var base = 0x20
        while (base <= 0x80 && (base in supported)) {
            val lines = sendOrNull("01%02X".format(base), 2000) ?: break
            val more = ObdParser.parseSupported(lines, base)
            if (more.isEmpty()) break
            supported += more
            base += 0x20
        }
        supportedPids = supported

        status("Identifying the car…")
        engineType = sendOrNull("0101", 2000)?.let { ObdParser.parseEngineType(it) } ?: EngineType.UNKNOWN
        vin = sendOrNull("0902", 3000)?.let { ObdParser.parseVin(it) }

        // Check if the "response count" speed-up works with this adapter.
        val fast = sendOrNull("010C1", 1500)
        useResponseCount = fast != null && ObdParser.parseMode01(fast, 0x0C) != null
        status("Connected")
    }

    /**
     * On K-line the adapter may have to wake the engine computer again before an answer comes. That
     * takes some seconds, and asking anew in the meantime would abort it.
     */
    private val answerTimeoutMs: Long get() = if (isCan) 1000 else 4000

    fun isSupported(pid: Pid): Boolean = supportedPids.isEmpty() || pid.code in supportedPids

    /** Reads one PID. Returns null if the car didn't answer with valid data. */
    suspend fun readPid(pid: Pid): Double? {
        val lines = readRaw(pid.request) ?: return null
        return ObdParser.decodePid(lines, pid)
    }

    /** Sends one mode-01 request (e.g. "016D") and returns the answer lines; null on timeout. */
    suspend fun readRaw(request: String): List<String>? {
        val cmd = if (useResponseCount) request + "1" else request
        return sendOrNull(cmd, answerTimeoutMs)
    }

    /**
     * One-off read used to discover which PIDs the car really answers. No response-count suffix,
     * a longer timeout, and the raw answer is returned for the Data tab.
     */
    suspend fun probePid(pid: Pid): Pair<Double?, String> {
        val lines = try {
            send(pid.request, maxOf(1500, answerTimeoutMs))
        } catch (e: ObdDisconnectedException) {
            throw e
        } catch (e: ObdException) {
            return null to "no response (timeout)"
        }
        return ObdParser.decodePid(lines, pid) to lines.joinToString(" ").ifEmpty { "(empty)" }
    }

    suspend fun readVoltage(): Double? = sendOrNull("ATRV", 1000)?.let { ObdParser.parseVoltage(it) }

    companion object {
        val PROTOCOL_NAMES = mapOf(
            1 to "SAE J1850 PWM",
            2 to "SAE J1850 VPW",
            3 to "ISO 9141-2",
            4 to "ISO 14230-4 KWP (5 baud)",
            5 to "ISO 14230-4 KWP (fast)",
            6 to "CAN 11bit 500k",
            7 to "CAN 29bit 500k",
            8 to "CAN 11bit 250k",
            9 to "CAN 29bit 250k",
            10 to "SAE J1939 CAN",
        )
    }
}
