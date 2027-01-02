// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The phone's own media keys, and what each one means here.
package mkd.ytmsd.phone

/** What the phone asked the playing to do, in the app's words and not the framework's. */
enum class MediaKey {
    /** Start the sound, or start something when nothing is standing yet. */
    PLAY,

    /** Put the sound down where it is. */
    PAUSE,

    /** The one button on the most headsets: whichever of the two the sound is not doing. */
    PLAY_PAUSE,

    /** The row after this one - the app's Next, with the shuffle and the pool in it. */
    NEXT,

    /** The row before this one, which under shuffle is the one the shuffle drew before this one. */
    PREVIOUS,

    /** Let go of the file, and the phone's bar with it. */
    STOP,
}

/** The rule: a key code and a key action in, an app's request out, or null for a key this app does not know. */
object MediaKeys {

    // `KeyEvent.ACTION_DOWN` and `ACTION_UP`. A headset sends both, and a rule that answered both is a
    // rule that plays the next track twice for one press of one button.
    const val ACTION_DOWN = 0
    const val ACTION_UP = 1

    // `KeyEvent.KEYCODE_MEDIA_*`, in the order the framework numbers them.
    const val KEYCODE_MEDIA_PLAY_PAUSE = 85
    const val KEYCODE_MEDIA_STOP = 86
    const val KEYCODE_MEDIA_NEXT = 87
    const val KEYCODE_MEDIA_PREVIOUS = 88
    const val KEYCODE_MEDIA_REWIND = 89
    const val KEYCODE_MEDIA_FAST_FORWARD = 90
    const val KEYCODE_MEDIA_PLAY = 126
    const val KEYCODE_MEDIA_PAUSE = 127

    /**
     * The key this app answers, or null for a key it leaves alone.
     * Only the press down is answered (see [ACTION_DOWN]).
     */
    fun actionOf(keyCode: Int, keyAction: Int): MediaKey? {
        if (keyAction != ACTION_DOWN) return null
        return when (keyCode) {
            KEYCODE_MEDIA_PLAY -> MediaKey.PLAY
            KEYCODE_MEDIA_PAUSE -> MediaKey.PAUSE
            KEYCODE_MEDIA_PLAY_PAUSE -> MediaKey.PLAY_PAUSE
            KEYCODE_MEDIA_NEXT, KEYCODE_MEDIA_FAST_FORWARD -> MediaKey.NEXT
            KEYCODE_MEDIA_PREVIOUS, KEYCODE_MEDIA_REWIND -> MediaKey.PREVIOUS
            KEYCODE_MEDIA_STOP -> MediaKey.STOP
            else -> null
        }
    }
}
