package io.github.beaverdamdemo.dieselobd.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.util.Log
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/**
 * Bluetooth Classic (RFCOMM / Serial Port Profile) connection to an ELM327.
 * Most cheap ELM327 adapters are this kind. The caller must hold BLUETOOTH_CONNECT.
 */
@SuppressLint("MissingPermission")
class BluetoothClassicTransport(private val device: BluetoothDevice) : ObdTransport {

    override val name: String = runCatching { device.name }.getOrNull() ?: device.address

    private var socket: BluetoothSocket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null
    @Volatile private var closed = false

    override fun connect() {
        closed = false
        // The socket is stored before connect() so close() from another thread can abort it.
        val s = try {
            device.createRfcommSocketToServiceRecord(SPP_UUID).also { socket = it; it.connect() }
        } catch (first: IOException) {
            if (closed) throw IOException("Cancelled", first)
            Log.w(TAG, "Standard SPP connect failed, trying channel 1 fallback", first)
            runCatching { socket?.close() }
            // Many ELM327 clones only accept a direct connection to RFCOMM channel 1.
            try {
                val m = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                (m.invoke(device, 1) as BluetoothSocket).also { socket = it; it.connect() }
            } catch (second: Exception) {
                if (closed) throw IOException("Cancelled", second)
                throw IOException("Could not connect to $name: ${first.message}", second)
            }
        }
        if (closed) {
            runCatching { s.close() }
            throw IOException("Cancelled")
        }
        socket = s
        input = s.inputStream
        output = s.outputStream
    }

    override fun write(data: ByteArray) {
        val out = output ?: throw IOException("Not connected")
        out.write(data)
        out.flush()
    }

    override fun read(buffer: ByteArray): Int {
        val inp = input ?: return -1
        return try {
            inp.read(buffer)
        } catch (e: IOException) {
            -1
        }
    }

    override fun close() {
        closed = true
        runCatching { input?.close() }
        runCatching { output?.close() }
        runCatching { socket?.close() }
        socket = null
        input = null
        output = null
    }

    companion object {
        private const val TAG = "BtClassic"
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}
