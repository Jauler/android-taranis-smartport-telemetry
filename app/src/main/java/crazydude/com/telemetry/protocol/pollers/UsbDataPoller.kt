package crazydude.com.telemetry.protocol.pollers

import android.hardware.usb.UsbDeviceConnection
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.util.SerialInputOutputManager
import crazydude.com.telemetry.protocol.*
import crazydude.com.telemetry.protocol.decoder.DataDecoder
import crazydude.com.telemetry.protocol.sniffer.SerialLink
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reads the telemetry from a USB serial port opened by [openPort]. It is connected from the
 * start. It ends once, by [disconnect] or by a read error, whichever comes first: the port (and
 * its connection) is closed, so that it can be opened again, and the end is reported as
 * [DataDecoder.Listener.onDisconnected].
 */
class UsbDataPoller(
    private val listener: DataDecoder.Listener,
    private val serialPort: UsbSerialPort,
    private val logFile: OutputStream?
) : DataPoller, SerialLink {
    private val outputManager: SerialInputOutputManager
    private var selectedProtocol: Protocol? = null
    private val ended = AtomicBoolean(false)

    /** Sees every byte received, before the protocol decoding (sniffer receiver commands). */
    @Volatile
    override var rawListener: ((ByteArray) -> Unit)? = null

    init {
        listener.onConnected()

        val protocolDetector =
            ProtocolDetector(object :
                ProtocolDetector.Callback {
                override fun onProtocolDetected(protocol: Protocol?) {
                    when (protocol) {

                        is CrsfProtocol -> {
                            selectedProtocol =
                                CrsfProtocol(
                                    listener
                                )
                            listener?.onProtocolDetected("CRSF")
                        }


                        is MAVLinkProtocol -> {
                            selectedProtocol =
                                MAVLinkProtocol(
                                    listener
                                )
                            listener?.onProtocolDetected("Mavlink v1")
                        }

                        is MAVLink2Protocol -> {
                            selectedProtocol = MAVLink2Protocol(
                                listener
                            )
                            listener?.onProtocolDetected("Mavlink v2")
                        }

                        is LinkTestProtocol -> {
                            selectedProtocol = LinkTestProtocol(
                                listener
                            )
                            listener?.onProtocolDetected("Link Test")
                        }

                        else -> end()
                    }
                }
            })

        outputManager =
            SerialInputOutputManager(serialPort, object : SerialInputOutputManager.Listener {
                override fun onRunError(e: Exception?) {
                    end()
                }

                override fun onNewData(data: ByteArray?) {
                    data?.let {
                        rawListener?.invoke(data)
                        logFile?.write(data)
                        data.forEach {
                            if (selectedProtocol != null) {
                                listener?.onTelemetryByte();
                                selectedProtocol?.process(it.toUByte().toInt())
                            } else {
                                listener?.onTelemetryByte();
                                protocolDetector.feedData(it.toUByte().toInt())
                            }
                        }
                        listener?.commit();
                    }
                }
            })
        outputManager.start()
    }

    override fun disconnect() {
        end()
    }

    /** The first call closes everything and reports the end; later ones do nothing. */
    private fun end() {
        if (!ended.compareAndSet(false, true)) return
        outputManager.stop()
        closePort()
        try {
            logFile?.close()
        } catch (e: IOException) {
        }
        listener.onDisconnected()
    }

    /** Commands to the receiver, written next to the reading of the telemetry. */
    override fun write(data: ByteArray) {
        if (ended.get()) throw IOException("not connected")
        serialPort.write(data, WRITE_TIMEOUT_MS)
    }

    /** Frees the port and its connection, so that it can be opened again. */
    private fun closePort() {
        try {
            serialPort.close()
        } catch (e: Exception) {
        }
    }

    companion object {
        private const val WRITE_TIMEOUT_MS = 500

        /**
         * Opens [serialPort] for reading. On failure everything is closed again (the port and
         * [connection]) and an IOException is thrown.
         */
        @Throws(IOException::class)
        fun openPort(serialPort: UsbSerialPort, connection: UsbDeviceConnection, baudrate: Int) {
            try {
                serialPort.open(connection)
                serialPort.setParameters(baudrate, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            } catch (e: Exception) {
                try {
                    serialPort.close()  // closes the connection too
                } catch (closing: Exception) {
                }
                connection.close()  // when the port never took it
                throw IOException("Cannot open the USB serial port: ${e.message}", e)
            }
        }
    }
}
