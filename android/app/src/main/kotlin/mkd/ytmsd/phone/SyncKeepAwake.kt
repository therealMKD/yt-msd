// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The one reason this app asks the phone to stay awake: a chain's sync is in progress. A sync is a
// queue of file pulls on one socket, and a socket only moves while the phone lets it.
package mkd.ytmsd.phone

import android.content.Context
import android.os.PowerManager
import android.util.Log
import java.util.concurrent.atomic.AtomicInteger

/**
 * The phone's own reason to stay awake, held while a chain's sync is running.
 * [begin] is called by the worker before it asks a host for anything and [end] when that chain's cycle
 * is over, whatever it did.
 */
class SyncKeepAwake(context: Context) {

    private val power = context.applicationContext
        .getSystemService(Context.POWER_SERVICE) as? PowerManager

    /** How many syncs are asking right now. The first [begin] acquires, the last [end] releases. */
    private val requests = AtomicInteger(0)

    /** Not reference counted: the counter above is the reference count, and one release puts it away. */
    private val lock: PowerManager.WakeLock? by lazy(LazyThreadSafetyMode.NONE) {
        runCatching {
            power?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, LOCK_TAG)?.apply {
                setReferenceCounted(false)
            }
        }.getOrNull()
    }

    /** Ask the phone to stay awake for one more sync. True when the lock is now held. */
    fun begin(): Boolean {
        if (requests.incrementAndGet() > 1) return isHeld
        val wake = lock ?: run {
            requests.decrementAndGet()
            return false
        }
        return try {
            wake.acquire(CEILING_MILLIS)
            true
        } catch (refused: Exception) {
            // A phone that will not grant it is a phone whose sync runs anyway, slower and possibly
            // less reliably - which is what every build of this app did before this file existed.
            requests.decrementAndGet()
            Log.w(TAG, "the phone would not let a sync keep it awake: $refused")
            false
        }
    }

    /** Say this sync is finished. The wake lock goes when the last one out has said so. */
    fun end() {
        if (requests.get() <= 0) return
        if (requests.decrementAndGet() > 0) return
        val wake = lock ?: return
        try {
            if (wake.isHeld) wake.release()
        } catch (already: Exception) {
            // The ceiling can expire between the last file landing and this call. Nothing to do about it.
            Log.w(TAG, "the sync wake lock was already gone: $already")
        }
    }

    /** Whether a sync is holding the phone awake right now. */
    val isHeld: Boolean get() = requests.get() > 0

    companion object {
        /** The name the phone's own battery screen shows. Android asks that it lead with the package. */
        private const val LOCK_TAG = "mkd.ytmsd.phone:sync"
        private const val TAG = "yt-msd"

        /**
         * How long the lock may be held without anyone releasing it, in milliseconds.
         * Measured against the largest honest sync this app can be asked for: four hundred recordings
         * over a home Wi-Fi link is tens of minutes, and the chain that would need this ceiling is a
         * chain whose socket has wedged with nobody watching.
         */
        const val CEILING_MILLIS = 6L * 60L * 60L * 1_000L
    }
}
