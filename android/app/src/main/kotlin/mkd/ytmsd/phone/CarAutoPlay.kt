// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The car that starts the music.
package mkd.ytmsd.phone

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * One Bluetooth audio device, as the app needs it: what to match it against, what to call it, and what
 * the phone says it is.
 */
data class CarDevice(
    val address: String,
    val name: String,
    val majorDeviceClass: Int,
    val deviceClass: Int,
)

/** What a car connecting means for the playing, before anything is asked to do it. */
enum class CarMove {
    /** The app is making sound. The phone moves it onto the car; the app touches nothing. */
    KEEP_PLAYING,

    /** A track is standing, on hold: the car's arrival starts that track again. */
    RESUME_STANDING,

    /** Nothing is standing but the session has a list: the car sets the list walking again. */
    CONTINUE_QUEUE,

    /**
     * Nothing is standing and the session has no list: the car starts something to listen to - one of
     * the files of the tab a window is showing, and the chain last played from when there is no window
     * to say which tab that is.
     */
    START_CHAIN,
}

/**
 * The car's rules, with no phone in them.
 * Which device is a car, what its arrival means, and what the Settings page says about the setting:
 * three small functions a check can drive with two numbers and three booleans, which is the whole of
 * what this app decides about a car.
 */
object CarAutoPlay {

    /**
     * The phone's own `BluetoothClass.Device.Major.AUDIO_VIDEO`, written as a number.
     * Written out rather than read off the framework, so these rules are checkable on a machine with
     * no framework in them.
     */
    const val MAJOR_AUDIO_VIDEO = 1024

    /** The phone's own `BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO`: 1056, from the same reading. */
    const val AUDIO_VIDEO_CAR_AUDIO = 1056

    /** No car picked: the app starts for any device the phone says is car audio. */
    const val ANY_CAR = ""

    /** What the app says when the car's arrival started the playing. */
    val startedWords = "The car connected, so yt-msd started playing - in shuffle order."

    /** What the app says when the car connected and the phone had nothing to start. */
    val nothingForCarWords = "The car connected, but this phone has no music to play."

    /** Is [device] the car this app waits for? */
    fun isCarAudio(device: CarDevice, chosenAddress: String): Boolean {
        if (chosenAddress.isNotEmpty()) return device.address == chosenAddress
        return device.majorDeviceClass == MAJOR_AUDIO_VIDEO &&
            device.deviceClass == AUDIO_VIDEO_CAR_AUDIO
    }

    /**
     * What a car's arrival means for the playing.
     * Sound already playing is left alone.
     */
    fun decide(makingSound: Boolean, standingOnTrack: Boolean, queueSize: Int): CarMove = when {
        makingSound -> CarMove.KEEP_PLAYING
        standingOnTrack -> CarMove.RESUME_STANDING
        queueSize > 0 -> CarMove.CONTINUE_QUEUE
        else -> CarMove.START_CHAIN
    }

    /**
     * The Settings page's line under the switch.
     * It says what the phone is waiting for, and on a phone that has not given the app its Bluetooth
     * it says so: a switch standing on a listener the phone will not let the app make is a switch
     * lying about the car.
     */
    fun settingsWords(on: Boolean, deviceName: String, permitted: Boolean): String = when {
        !on -> "off - the car starts nothing"
        !permitted -> "on - needs the Bluetooth permission to hear the car"
        deviceName.isBlank() -> "on - waiting for a car to connect. $DRIVE_WORDS"
        else -> "on - waiting for $deviceName. $DRIVE_WORDS"
    }

    /** The second half of that line: what the car does once it has started. */
    private const val DRIVE_WORDS =
        "It starts in shuffle order, and plays through whatever \"stop after current\" is set to."

    /** The row that puts the picking back to "any car", in the words that say whether it is the picked one. */
    fun anyCarWords(chosen: Boolean): String =
        if (chosen) "Any car audio - this one" else "Any car audio"

    /** One of the phone's paired audio devices, in the words that say whether it is the picked one. */
    fun deviceWords(name: String, chosen: Boolean): String =
        if (chosen) "$name - this one" else name
}

/** The phone's Bluetooth, read for the one thing this app wants from it: a car's audio came up. */
class CarAudio(private val context: Context, private val onCar: (CarDevice) -> Unit) {

    /** Start listening, and stop when what this returns is closed. */
    fun follow(): AutoCloseable {
        if (!permitted(context)) return AutoCloseable { }
        val listener = object : BroadcastReceiver() {
            override fun onReceive(where: Context, what: Intent) {
                val device = what.deviceOrNull() ?: return
                val read = of(device)
                val state = what.connectionState()
                // The one line the app writes about a car, on the tag it already writes to. This is a
                // broadcast whose shape the app cannot see coming and cannot test against a real head
                // unit, and "the car never starts the music" deserves one line that says what the phone
                // actually said.
                Log.i(
                    LOG_TAG, "a2dp " + read.address + " state=" + state +
                        " class=" + read.majorDeviceClass + "/" + read.deviceClass +
                        " name=\"" + read.name + "\""
                )
                if (state != BluetoothProfile.STATE_CONNECTED) return
                onCar(read)
            }
        }
        ContextCompat.registerReceiver(
            context,
            listener,
            IntentFilter(A2DP_CONNECTION_STATE_CHANGED),
            // A listener on a system broadcast is not a door the app opens to other apps - the same
            // answer `PhoneVolume.follow` gives for the phone's own volume.
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        return AutoCloseable { runCatching { context.unregisterReceiver(listener) } }
    }

    /**
     * The audio devices this phone is paired with, in the words the Settings page lists them in.
     * Paired and not merely in range: this app asks for no scan and no location permission, and a scan
     * is the one thing that needs them.
     */
    fun pairedAudioDevices(): List<CarDevice> {
        if (!permitted(context)) return emptyList()
        val adapter = adapter(context) ?: return emptyList()
        return runCatching { adapter.bondedDevices.orEmpty() }
            .getOrDefault(emptyList())
            .filter { it.bondState == BluetoothDevice.BOND_BONDED }
            .filter { device ->
                val major = device.bluetoothClass?.majorDeviceClass ?: -1
                major == BluetoothClass.Device.Major.AUDIO_VIDEO ||
                    major == BluetoothClass.Device.Major.PHONE
            }
            .map { of(it) }
            .sortedWith(compareBy({ it.name.isBlank() }, { it.name.lowercase() }, { it.address }))
    }

    private fun of(device: BluetoothDevice): CarDevice = CarDevice(
        address = device.address.orEmpty(),
        name = runCatching { device.name }.getOrNull().orEmpty(),
        majorDeviceClass = device.bluetoothClass?.majorDeviceClass ?: -1,
        deviceClass = device.bluetoothClass?.deviceClass ?: -1,
    )

    /** The device the broadcast names - `BluetoothDevice.EXTRA_DEVICE` is public on every API this app runs on. */
    private fun Intent.deviceOrNull(): BluetoothDevice? =
        @Suppress("DEPRECATION") extras?.getParcelable(BluetoothDevice.EXTRA_DEVICE)

    /** The connection state the broadcast carries, or -1 for a broadcast that carries none. */
    private fun Intent.connectionState(): Int {
        for (name in STATE_EXTRA_NAMES) if (hasExtra(name)) return getIntExtra(name, -1)
        return -1
    }

    companion object {

        /**
         * `BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED`, in the string the framework uses.
         * Named by the string for the reason [PhoneVolume] names its own: the string is the same on
         * every phone, and a symbol an SDK has decided to hide is not a symbol to build on.
         */
        const val A2DP_CONNECTION_STATE_CHANGED =
            "android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED"

        /** The tag the app writes its one line about a car's arrival to, the tag the rest of the app writes to. */
        private const val LOG_TAG = "yt-msd"

        /** The names a profile's connection broadcast has carried its new state under. See [connectionState]. */
        private val STATE_EXTRA_NAMES = listOf(
            "android.bluetooth.device.extra.STATE",
            "android.bluetooth.adapter.extra.CONNECTION_STATE",
        )

        /**
         * Has the person let this app see its own Bluetooth? Only from Android 12, which is when
         * `BLUETOOTH_CONNECT` came in.
         */
        fun permitted(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED

        /** The phone's Bluetooth, or null for a phone with no Bluetooth to read. */
        private fun adapter(context: Context): BluetoothAdapter? =
            runCatching { context.getSystemService(BluetoothManager::class.java)?.adapter }.getOrNull()
    }
}
