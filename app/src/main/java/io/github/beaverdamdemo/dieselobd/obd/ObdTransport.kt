package io.github.beaverdamdemo.dieselobd.obd

/**
 * A raw byte pipe to an ELM327 adapter.
 *
 * Everything above this (ELM327 commands, PIDs, UI, recording) is transport independent,
 * so adding BLE later only means adding another implementation of this interface.
 */
interface ObdTransport {
    /** Human readable name, e.g. the Bluetooth device name. */
    val name: String

    /** Opens the connection. Blocking; call from an IO dispatcher. Throws on failure. */
    fun connect()

    /** Writes bytes. Throws IOException if the connection is gone. */
    fun write(data: ByteArray)

    /**
     * Blocks until at least one byte is available and copies it into [buffer].
     * Returns the number of bytes read, or -1 when the connection is closed.
     */
    fun read(buffer: ByteArray): Int

    fun close()
}
