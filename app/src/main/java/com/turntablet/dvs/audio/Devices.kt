package com.turntablet.dvs.audio

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.turntablet.dvs.NativeEngine

data class AudioEndpoint(val id: Int, val name: String, val type: Int, val channels: List<Int>)

/** Enumerates what Android itself can see. Class-compliant USB interfaces show up here. */
object AudioDevices {
    fun outputs(context: Context): List<AudioEndpoint> = enumerate(context, AudioManager.GET_DEVICES_OUTPUTS)
    fun inputs(context: Context): List<AudioEndpoint> = enumerate(context, AudioManager.GET_DEVICES_INPUTS)

    private fun enumerate(context: Context, flags: Int): List<AudioEndpoint> {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return am.getDevices(flags).map {
            AudioEndpoint(
                id = it.id,
                name = describe(it),
                type = it.type,
                channels = it.channelCounts.toList(),
            )
        }
    }

    private fun describe(d: AudioDeviceInfo): String {
        val kind = when (d.type) {
            AudioDeviceInfo.TYPE_USB_DEVICE -> "USB"
            AudioDeviceInfo.TYPE_USB_HEADSET -> "USB headset"
            AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB accessory"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Speaker"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Headphones"
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Headset"
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Mic"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth"
            else -> "Device"
        }
        return "$kind: ${d.productName}"
    }
}

/** A Native Instruments interface we know how to drive ourselves. */
data class CaiaqDeviceInfo(val device: UsbDevice, val label: String)

/** A Pioneer DJ device; [supported] when the native DJM table has an entry for it. */
data class PioneerDeviceInfo(val device: UsbDevice, val label: String, val supported: Boolean)

/**
 * Finds and opens Native Instruments "caiaq" interfaces.
 *
 * Android's audio stack ignores these entirely - they are not USB Audio
 * Class compliant - so we take the raw file descriptor and run the
 * protocol ourselves in native code.
 */
object UsbAudio {
    private const val TAG = "TurnTablet"
    private const val ACTION_PERMISSION = "com.turntablet.dvs.USB_PERMISSION"

    const val VID_NATIVE_INSTRUMENTS = 0x17cc

    private val knownProducts = mapOf(
        0x1978 to "Audio 8 DJ",
        0x0839 to "Audio 4 DJ",
        0x041c to "Audio 2 DJ",
        0x041d to "Traktor Audio 2",
        0x1915 to "Session I/O",
        0x0d8d to "Guitar Rig Mobile",
        0x0815 to "Audio Kontrol 1",
    )

    /** Pioneer DJ (newer products) and Pioneer Corp. (the original DJM-750). */
    const val VID_PIONEER_DJ = 0x2b73
    const val VID_PIONEER = 0x08e4

    /** Connections are held here so the descriptor stays valid while streaming. */
    @Volatile
    private var connection: UsbDeviceConnection? = null
    /** UsbDevice.deviceName of [connection], so the probe can tell a live device. */
    @Volatile
    private var connectedName: String? = null

    /** Every Pioneer device attached; the label comes from the native table when it knows it. */
    fun findPioneerDevices(context: Context): List<PioneerDeviceInfo> {
        val um = context.getSystemService(Context.USB_SERVICE) as UsbManager
        return um.deviceList.values
            .filter { it.vendorId == VID_PIONEER_DJ || it.vendorId == VID_PIONEER }
            .map {
                val known = NativeEngine.nativePioneerModelName(it.vendorId, it.productId)
                val label = known.ifEmpty {
                    it.productName ?: String.format("Pioneer device %04x", it.productId)
                }
                PioneerDeviceInfo(it, label, known.isNotEmpty())
            }
    }

    /** Every attached USB device, for the probe report. */
    fun allDevices(context: Context): List<UsbDevice> {
        val um = context.getSystemService(Context.USB_SERVICE) as UsbManager
        return um.deviceList.values.sortedBy { it.deviceName }
    }

    /**
     * Builds the probe report for [device] (permission must already be held).
     * If it is the device streaming now, its open connection is used and left
     * alone; otherwise a separate connection is opened for the probe, so the
     * stream on another device is not disturbed. Blocking.
     */
    fun probe(
        context: Context,
        device: UsbDevice,
        inPairs: IntArray,
        outPairs: IntArray,
        lineInputs: Boolean,
    ): String {
        val sb = StringBuilder()
        sb.append("==== TurnTablet USB probe, ${java.util.Date()} ====\n")
        sb.append("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ")
            .append("${Build.MANUFACTURER} ${Build.MODEL}, ABIs ${Build.SUPPORTED_ABIS.joinToString()}\n")
        sb.append("routing: in pairs ${inPairs.joinToString()} out pairs ${outPairs.joinToString()} ")
            .append(if (lineInputs) "LINE\n" else "PHONO\n")
        sb.append("Android sees: $device\n")
        val live = connection
        if (live != null && connectedName == device.deviceName) {
            sb.append(NativeEngine.nativeUsbProbe(live.fileDescriptor, device.vendorId,
                device.productId, true, inPairs, outPairs, lineInputs))
        } else {
            val um = context.getSystemService(Context.USB_SERVICE) as UsbManager
            val conn = um.openDevice(device)
            if (conn == null) {
                sb.append("openDevice returned null - no permission, or the device went away\n")
            } else {
                try {
                    sb.append(NativeEngine.nativeUsbProbe(conn.fileDescriptor, device.vendorId,
                        device.productId, false, inPairs, outPairs, lineInputs))
                } finally {
                    conn.close()
                }
            }
        }
        sb.append("\n")
        return sb.toString()
    }

    fun findDevices(context: Context): List<CaiaqDeviceInfo> {
        val um = context.getSystemService(Context.USB_SERVICE) as UsbManager
        return um.deviceList.values
            .filter { it.vendorId == VID_NATIVE_INSTRUMENTS }
            .map {
                val product = knownProducts[it.productId]
                    ?: it.productName
                    ?: String.format("NI device %04x", it.productId)
                CaiaqDeviceInfo(it, product)
            }
    }

    fun hasPermission(context: Context, device: UsbDevice): Boolean {
        val um = context.getSystemService(Context.USB_SERVICE) as UsbManager
        return um.hasPermission(device)
    }

    /** A permission request that is on screen; only its newest callback is kept. */
    private class PendingPermission(val context: Context, @Volatile var onResult: (Boolean) -> Unit) {
        var receiver: BroadcastReceiver? = null
    }

    private val pendingPermissions = HashMap<String, PendingPermission>()

    /**
     * Asks the user for access. [onResult] is called with whether it was
     * granted; Android shows its own dialog, we cannot grant this ourselves.
     * Asking again while a request for the same device is still open does not
     * register a second receiver; it just replaces the callback.
     */
    fun requestPermission(context: Context, device: UsbDevice, onResult: (Boolean) -> Unit) {
        val um = context.getSystemService(Context.USB_SERVICE) as UsbManager
        if (um.hasPermission(device)) {
            onResult(true)
            return
        }

        val key = device.deviceName
        synchronized(pendingPermissions) {
            val existing = pendingPermissions[key]
            if (existing != null) {
                if (existing.context === context) {
                    existing.onResult = onResult
                    return
                }
                // Registered through another context (the old activity is
                // gone), so its receiver is dead: drop it and ask afresh.
                existing.receiver?.let { r -> runCatching { existing.context.unregisterReceiver(r) } }
                pendingPermissions.remove(key)
            }
        }

        val pending = PendingPermission(context, onResult)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (intent.action != ACTION_PERMISSION) return
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                runCatching { context.unregisterReceiver(this) }
                synchronized(pendingPermissions) {
                    if (pendingPermissions[key] === pending) pendingPermissions.remove(key)
                }
                pending.onResult(granted)
            }
        }
        pending.receiver = receiver
        synchronized(pendingPermissions) { pendingPermissions[key] = pending }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(ACTION_PERMISSION),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        var flags = PendingIntent.FLAG_UPDATE_CURRENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            flags = flags or PendingIntent.FLAG_MUTABLE
        }
        val pi = PendingIntent.getBroadcast(
            context, 0, Intent(ACTION_PERMISSION).setPackage(context.packageName), flags,
        )
        um.requestPermission(device, pi)
    }

    /** Opens the device and returns its usbdevfs descriptor, or -1. */
    fun openFd(context: Context, device: UsbDevice): Int {
        closeConnection()
        val um = context.getSystemService(Context.USB_SERVICE) as UsbManager
        val conn = um.openDevice(device)
        if (conn == null) {
            Log.e(TAG, "openDevice returned null for ${device.deviceName}")
            return -1
        }
        connection = conn
        connectedName = device.deviceName
        return conn.fileDescriptor
    }

    fun closeConnection() {
        connection?.close()
        connection = null
        connectedName = null
    }
}
