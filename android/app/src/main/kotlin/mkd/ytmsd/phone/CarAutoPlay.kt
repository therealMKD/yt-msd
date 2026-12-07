// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The car that starts the music. A person who has left the app playing and climbs into a car wants two things
// and no more: the sound that was already playing to go on playing out of the car's speakers, and - if they
// paused it in the house - the folder to start again as they pull out of the drive.
//
// The first of those is the phone's and not the app's: the phone re-routes audio of the media kind to a
// Bluetooth audio sink by itself (see [PhonePlayer]'s audio attributes - `USAGE_MEDIA` is what makes that
// true), and a player re-prepared for a route change is a gap in a track, sometimes the track begun again from
// its top. So the app's whole part is the hearing, and the starting.
//
// Only the rules are here in plain Kotlin, with the reading of the phone's Bluetooth in [CarAudio] beside them
// - the split [PlayQueue] and [PhoneSync] are: the rules can be checked without a phone, and the phone is read
// only where a phone is needed.
//
// The rule that shapes everything below is the one the person set: this happens when they left the app open in
// the background playing, and at no other time. So the listener that hears the car lives and dies with the
// phone's play bar for this app (see [PlaybackService]) - the same claim that lets the sound go on with the
// window off the screen. Swipe the app out of Recents, press Stop, or switch the notification off, and the
// claim is gone, the listener with it, and the car can start nothing. Nothing here waits for a car: no service,
// no boot receiver, no restart. A music player that plays by itself when nobody left it open is a music player
// that has started playing on its own in somebody's pocket.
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
 * One Bluetooth audio device, as the app needs it: what to match it against, what to call it, and what the
 * phone says it is.
 *
 * Plain numbers rather than the phone's own `BluetoothDevice`, so the rules of [CarAutoPlay] - which device is
 * a car, and what a car's arrival means for the playing - can be checked without a phone and without a
 * Bluetooth stack.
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

    /** Nothing is standing and the session has no list: the car starts the chain last played from. */
    START_CHAIN,
}

/**
 * The car's rules, with no phone in them.
 *
 * Which device is a car, what its arrival means, and what the Settings page says about the setting: three small
 * functions a check can drive with two numbers and three booleans, which is the whole of what this app decides
 * about a car.
 */
object CarAutoPlay {

    /**
     * The phone's own `BluetoothClass.Device.Major.AUDIO_VIDEO`, written as a number.
     *
     * Written out rather than read off the framework, so these rules are checkable on a machine with no
     * framework in them. `javap` on this SDK's `android.jar` gives 1024, and a class of device is fixed by the
     * Bluetooth specification rather than by an SDK version.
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

    /**
     * Is [device] the car this app waits for?
     *
     * With a device picked, that device and nothing else: a class of device is what the device chose to
     * advertise, plenty of head units advertise `AUDIO_VIDEO_UNCATEGORIZED` or the phone-class of a hands-free
     * kit, and "Any car audio" is the row a person presses when they meant any - so the picking narrows the
     * waiting, which is the only way it can also be trusted. With nothing picked, the class decides, and it
     * decides for a phone that has never been told which of its devices is its car.
     */
    fun isCarAudio(device: CarDevice, chosenAddress: String): Boolean {
        if (chosenAddress.isNotEmpty()) return device.address == chosenAddress
        return device.majorDeviceClass == MAJOR_AUDIO_VIDEO &&
            device.deviceClass == AUDIO_VIDEO_CAR_AUDIO
    }

    /**
     * What a car's arrival means for the playing.
     *
     * Sound already playing is left alone. Everything else is a start, and the starts are in the order a person
     * would name them: the track they had on hold, then the list the session was walking, then the chain they
     * last played from.
     */
    fun decide(makingSound: Boolean, standingOnTrack: Boolean, queueSize: Int): CarMove = when {
        makingSound -> CarMove.KEEP_PLAYING
        standingOnTrack -> CarMove.RESUME_STANDING
        queueSize > 0 -> CarMove.CONTINUE_QUEUE
        else -> CarMove.START_CHAIN
    }

    /**
     * The Settings page's line under the switch.
     *
     * It says what the phone is waiting for, and on a phone that has not given the app its Bluetooth it says
     * so: a switch standing on a listener the phone will not let the app make is a switch lying about the car.
     */
    fun settingsWords(on: Boolean, deviceName: String, permitted: Boolean): String = when {
        !on -> "off - the car starts nothing"
        !permitted -> "on - needs the Bluetooth permission to hear the car"
        deviceName.isBlank() -> "on - waiting for a car to connect. $DRIVE_WORDS"
        else -> "on - waiting for $deviceName. $DRIVE_WORDS"
    }

    /**
     * The second half of that line: what the car does once it has started.
     *
     * It is said here because this is the one page a person stands on before they trust the phone to a drive,
     * and the thing they are trusting is that a folder they left "stop after current" on will not go silent
     * half way into it - which is the rule a drive answers by (see [PlayQueue.setAsideStopAfter]).
     */
    private const val DRIVE_WORDS =
        "It starts in shuffle order, and plays through whatever \"stop after current\" is set to."

    /** The row that puts the picking back to "any car", in the words that say whether it is the picked one. */
    fun anyCarWords(chosen: Boolean): String =
        if (chosen) "Any car audio - this one" else "Any car audio"

    /** One of the phone's paired audio devices, in the words that say whether it is the picked one. */
    fun deviceWords(name: String, chosen: Boolean): String =
        if (chosen) "$name - this one" else name
}

/**
 * The phone's Bluetooth, read for the one thing this app wants from it: a car's audio came up.
 *
 * The broadcast is `BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED` - A2DP is the profile that carries music, so
 * earbuds, a car and a smart speaker all say the same thing, and the class of device the named device carries is
 * what tells them apart (see [CarAutoPlay.isCarAudio]).
 *
 * A broadcast and not a callback, because the callback this app would rather have is not its to have:
 * `BluetoothAdapter.registerProfileConnectionListener` is not in this SDK's `android.jar` - `javap` answers
 * `getProfileConnectionState(int)` and nothing else - which makes it a system API an app cannot register. A
 * receiver on a system broadcast is what is left, and it is enough: the broadcast arrives on the main thread,
 * which is the thread the playing belongs to.
 */
class CarAudio(private val context: Context, private val onCar: (CarDevice) -> Unit) {

    /**
     * Start listening, and stop when what this returns is closed.
     *
     * The same shape [PhoneVolume.follow] returns, for the same reason: whoever started the listening is the one
     * who can take it off the phone, and this app's listener is taken off when the phone's play bar for this
     * app is taken down (see [PlaybackService]) - which is the moment the app stops being open in the
     * background, and so the moment a car stops being able to start anything.
     *
     * A phone that has not given the app its Bluetooth gets a listener that hears nothing, and no exception:
     * `registerReceiver` on a permission the app does not hold is answered with a `SecurityException` on some
     * phones and with silence on others, and that difference is not worth finding out on a person's drive.
     */
    fun follow(): AutoCloseable {
        if (!permitted(context)) return AutoCloseable { }
        val listener = object : BroadcastReceiver() {
            override fun onReceive(where: Context, what: Intent) {
                val device = what.deviceOrNull() ?: return
                val read = of(device)
                val state = what.connectionState()
                // The one line the app writes about a car, on the tag it already writes to. This is a broadcast
                // whose shape the app cannot see coming and cannot test against a real head unit, and "the car
                // never starts the music" deserves one line that says what the phone actually said.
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
            // A listener on a system broadcast is not a door the app opens to other apps - the same answer
            // `PhoneVolume.follow` gives for the phone's own volume.
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        return AutoCloseable { runCatching { context.unregisterReceiver(listener) } }
    }

    /**
     * The audio devices this phone is paired with, in the words the Settings page lists them in.
     *
     * Paired and not merely in range: this app asks for no scan and no location permission, and a scan is the
     * one thing that needs them. A car the phone has never met cannot be this phone's car, and the phone meets
     * the car before the app is ever asked about it.
     *
     * Phone-class devices are on the list too. That is the class a head unit that carries its music as a phone
     * call comes in under, and a person picking their car off a list is better served by a list a little too
     * long than by a list missing the one entry they need.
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

    /**
     * The connection state the broadcast carries, or -1 for a broadcast that carries none.
     *
     * Read by the strings, for the reason the action itself is named by its string (see
     * [A2DP_CONNECTION_STATE_CHANGED]): the symbol for this extra is not in this SDK's `android.jar` - `javap`
     * on `android.bluetooth.BluetoothDevice` answers `EXTRA_DEVICE` and no `EXTRA_STATE` - while the profile's
     * connection broadcast has carried the new state under the first of these names since A2DP was made public.
     * The second is read as well, being the name the adapter's own connection broadcast uses for the same
     * number, and the line the app writes about the arrival says the state it read, so a phone that answers
     * neither is a phone whose line says `state=-1` rather than a phone that played nothing and said nothing.
     *
     * A broadcast that carries no state is not treated as a connection. Answering "connected" to one would make
     * the phone start music as a person switched the car off, which is the worse of the two wrong answers.
     */
    private fun Intent.connectionState(): Int {
        for (name in STATE_EXTRA_NAMES) if (hasExtra(name)) return getIntExtra(name, -1)
        return -1
    }

    companion object {

        /**
         * `BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED`, in the string the framework uses.
         *
         * Named by the string for the reason [PhoneVolume] names its own: the string is the same on every
         * phone, and a symbol an SDK has decided to hide is not a symbol to build on. Read off this SDK's
         * `android.jar` with `javap`.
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
         * Has the person let this app see its own Bluetooth?
         *
         * Only from Android 12, which is when `BLUETOOTH_CONNECT` came in. Asked of a phone older than that, an
         * unknown permission's name answers `PERMISSION_DENIED`, and a switch that believed it would tell the
         * person on a 2018 phone that they owe the app a permission their phone has never heard of - on those
         * phones `BLUETOOTH` was granted at install, and the manifest asks for it up to API 30.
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
