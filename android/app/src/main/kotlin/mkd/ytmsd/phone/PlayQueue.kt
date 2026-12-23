// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// Which track plays next, and what "next" means. The desktop has had this for as long as it has played
// playlists: a shuffle that picks out of the tracks not played yet, a Previous that walks back through the
// order shuffle made, and a "stop after current" button with three states. This is the same behaviour, in
// plain Kotlin, with no Android and no player in it, so the rules can be checked without a phone - and so the
// window is a reader of these rules rather than the place they live.
//
// The words are the desktop's own words (`set_stop_after_current` and `_finish_stop_after_current` in
// `yt_msd_gui.pyx`): a phone that says something else about the same control is two programs describing one
// control differently, which is how a manual and a support answer stop agreeing.
package mkd.ytmsd.phone

import kotlin.random.Random

/**
 * "Stop after current", cycled one click at a time - the same three states the desktop's
 * `STOP_AFTER_OFF` / `STOP_AFTER_ONCE` / `STOP_AFTER_ALWAYS` name, with the same labels.
 */
enum class StopAfter(val label: String) {
    /** A track ending advances to the next one, exactly as it always did. */
    OFF("Off"),

    /** The current track is the last one; when it ends the state returns to Off. */
    ONCE("Once"),

    /** Every track stops when it ends, until the button is clicked again. */
    ALWAYS("Always"),
}

/** The sentences this control says, in the desktop's words. */
object PlaybackWords {
    val stopAfterOff = "Stop after current: off - playback will advance to the next track."
    val stopAfterOnce = "Stop after current: once - this track is the last one."
    val stopAfterAlways = "Stop after current: always - every track stops when it ends."
    val stoppedAfterOnce = "Stopped after the current track."
    val stoppedAfterAlways = "Stopped after the current track - Stop after current is still on."

    /** The desktop's tooltips, so a long-press on a phone says what a hover says on the desktop. */
    val stopAfterTooltips = mapOf(
        StopAfter.OFF to "Stop After Current: Off - playback advances to the next track.",
        StopAfter.ONCE to "Stop After Current: Once - this track is the last one, then the button returns to Off.",
        StopAfter.ALWAYS to "Stop After Current: Always - every track stops when it ends.",
    )

    val shuffleOn = "Shuffle is on - each Next is one of the tracks not played yet."
    val shuffleOff = "Shuffle is off - each Next is the track after this one."
    val noNext = "This is the last track in the host's list."
    val noPrevious = "This is the first track in the host's list."
    val nothingPlaying = "Nothing is playing - pick a file, or press Play."

    /** Shuffle across tabs, in the words the Settings page's line and a shuffle press say. */
    val shuffleAcrossTabsOn =
        "Shuffle across tabs is on - each Next is a file of any chain tab that has not been played yet."
    val shuffleAcrossTabsOff = "Shuffle across tabs is off - each Next is a file of the tab you are on."

    /** What a shuffle press means right now, in the one sentence the status line shows. */
    fun shuffleWords(shuffled: Boolean, acrossTabs: Boolean): String = when {
        !shuffled -> shuffleOff
        acrossTabs -> shuffleAcrossTabsOn
        else -> shuffleOn
    }

    /**
     * The now-playing sheet's two small lines.
     *
     * They are the two lines of the sheet's own status block: what is playing, and what comes after it. The
     * second one has no answer while shuffle is on - a shuffle's next is one of the tracks not played yet,
     * picked when the track now playing ends, so a phone that named one would be naming a guess. The line
     * says the reason instead of the guess, in the same words the shuffle's own press says it in.
     */
    fun nowPlayingWords(what: String): String = "Now playing: $what"
    fun upNextWords(what: String): String = "Up next: $what"
    val nowPlayingNothing = "Now playing: nothing"
    val upNextNothing = "Up next: nothing after this track"

    /** The same words the shuffle's own press says, cut to what the sheet's line can carry. */
    val upNextShuffle = "Up next: Shuffle is on"
}

/**
 * One file of the pool a shuffle draws out of when the phone shuffles across tabs: the chain it belongs to
 * and the row that chain's tab shows for it.
 *
 * The chain is named and not implied, because the same recording name can exist on two PCs - `Sermon 12.mp3`
 * on the study PC and on the study PC's twin - and a shuffle that picked by name alone would play one and
 * check the row of the other.
 */
data class PoolRow(val chainKey: String, val track: Track)

/**
 * The session's names when a shuffle draws out of every chain tab.
 *
 * [PlayQueue] names the tracks it walks as strings, and the window reads that list by position, so a pool
 * spanning tabs needs a name that carries its tab in it: the chain key, the separator, the file's own name.
 * A chain key is `ip:port:code` and a file name is a file name, so the two are told apart by the separator
 * and not by shape.
 */
object ShufflePool {

    /** The character between a pool name's chain key and its file name. A file name cannot carry it. */
    const val SEPARATOR = "\u0000"

    fun key(chainKey: String, name: String): String = chainKey + SEPARATOR + name

    /** The chain a pool name names. */
    fun chainOf(key: String): String = key.substringBefore(SEPARATOR)

    /** The file a pool name names. A plain file name - the name of a session that is not pooled - is itself. */
    fun nameOf(key: String): String = key.substringAfter(SEPARATOR)

    /** The pool as the session's list of names, in the order the tabs are in. */
    fun keys(rows: List<PoolRow>): List<String> = rows.map { key(it.chainKey, it.track.name) }
}
/**
 * The host's file list as a playing session.
 *
 * [names] is the list the host named, in the host's order. [index] is where the session is standing, and -1
 * means a track has not been started yet. Under shuffle, `history` is the order the session has played in,
 * which is what makes Previous mean "the one I heard before this one" and not "the one above it in the list".
 */
class PlayQueue(names: List<String>, private val random: Random = Random.Default) {

    /**
     * The tracks this session plays out of, in the order the list on the screen shows them.
     *
     * It is a `var` and not a `val` because the list a phone is playing out of is the list on its screen,
     * and the screen has more than one list: the tabs are one per chain. A session that was built once, out
     * of an empty list, and never given the rows that arrived, has nothing to walk - which is the whole of
     * "Prev/Next doesn't work, it says there are no other files that can be played", and why [reseed]
     * exists.
     */
    var names: List<String> = names
        private set

    var index: Int = -1
        private set

    var shuffled: Boolean = false
        private set

    var stopAfter: StopAfter = StopAfter.OFF
        private set

    /** The tracks played in shuffle order, oldest first. The desktop keeps this the same way. */
    private val history = mutableListOf<Int>()

    /**
     * The state the square was standing on when a car's drive took it off, or null when nobody took it.
     *
     * It lives here and not in the process because the square is the session's state, and a session is what a
     * drive is: the square's three states, the cycle through them, and the keeping of a state that was stood
     * aside for the length of a drive are one thing, and one place.
     */
    private var stopAfterSetAside: StopAfter? = null

    val size: Int get() = names.size

    /**
     * Change the list this session plays out of, standing on [keep] when the new list holds it.
     *
     * The session's own settings - shuffle, stop-after-current - are kept, because they are the person's
     * settings and not the list's: switching from one chain's tab to another is not a person asking for
     * shuffle to be turned off. The shuffle's order is rebuilt, because an order made out of one chain's
     * tracks is not an order over another chain's tracks, and standing on the track that is playing, when
     * the new list holds it, is what keeps a track playing across a switch.
     *
     * A new list that does not hold the track the session stands on takes it on at the end of itself. A word
     * typed into the search box takes rows off the screen; it is not a person asking the track that is
     * playing to stop being the track they are standing on, and a session that answered by standing on
     * nothing is a bar that has stopped knowing what it is playing - which is what a rotation did to a
     * phone with a search word typed in. The rows on the screen keep the numbers they had; the standing
     * track is the one extra name, at the end, where a Next that has walked the visible rows comes back
     * around to it.
     *
     * What the shuffle has played carries over the same way, as names and not as numbers. A sync fills the
     * list on the screen a file at a time, and every file that lands runs through here: a session that threw
     * its order away on each one of them is a shuffle that starts again with the tracks it has just played,
     * and a bar whose Previous says nothing came before this one in the middle of a folder. The tracks heard
     * come back at the numbers the new list gives them, in the order they were heard, with the standing track
     * last - the place [previous] walks back from. A list that holds none of them - another tab's rows -
     * leaves no order behind, which is the rebuilt order a tab switch asks for.
     */
    fun reseed(names: List<String>, keep: String? = null): Int {
        val heard = history.mapNotNull { this.names.getOrNull(it) }
        this.names = if (keep != null && keep !in names) names + keep else names
        history.clear()
        index = keep?.let { this.names.indexOf(it) } ?: -1
        if (shuffled) {
            heard.mapNotNull { name -> this.names.indexOf(name).takeIf { at -> at >= 0 } }
                .distinct()
                .filter { at -> at != index }
                .forEach { at -> history.add(at) }
            if (index >= 0) history.add(index)
        }
        return index
    }

    /** The track the session is standing on, or null when it has not started. */
    fun current(): String? = names.getOrNull(index)

    /**
     * Stand on the track named [name] and count it as played. This is what a list click, a Play, and a
     * Prev/Next all do, and it is why the shuffle order knows where the session has been.
     */
    fun select(name: String): Int = selectAt(names.indexOf(name))

    /** Stand on the track at position [at]. */
    fun selectAt(at: Int): Int {
        if (at < 0 || at >= names.size) return -1
        index = at
        if (shuffled && at !in history) history.add(at)
        return at
    }

    /**
     * Turn shuffle on or off.
     *
     * Turning it on seeds the order with the track that is playing, so the track a person is hearing is not
     * one of the tracks the shuffle can pick again immediately. Turning it off throws the order away, which
     * is what the desktop's `toggle_shuffle` does.
     */
    fun toggleShuffle(): Boolean {
        shuffled = !shuffled
        history.clear()
        if (shuffled && index >= 0) history.add(index)
        return shuffled
    }

    /**
     * The next track, in the desktop's rule: under shuffle a random one of the tracks not played yet, and
     * when the shuffle has played everything, a fresh order that does not repeat the track just heard.
     * Without shuffle, the track after this one, and null when this is the last one.
     */
    fun next(): Int? {
        if (names.isEmpty()) return null
        if (shuffled) {
            val unplayed = names.indices.filter { it !in history }
            val pool = if (unplayed.isNotEmpty()) {
                unplayed
            } else {
                // Everything has been played: the order starts again, and the track playing now is not the
                // one it starts with. A list of one track has nowhere to go but the same track.
                history.clear()
                if (index >= 0) history.add(index)
                names.indices.filter { it != index }.ifEmpty { names.indices.toList() }
            }
            val picked = pool.random(random)
            history.add(picked)
            index = picked
            return picked
        }
        if (index < 0) {
            index = 0
            return 0
        }
        if (index + 1 >= names.size) return null
        index += 1
        return index
    }

    /**
     * The track before this one. Under shuffle that is the track the shuffle played before this one, walked
     * back out of the order; with nothing behind it, and off shuffle, it is the track above this one in the
     * list. Null at the front of the list.
     */
    fun previous(): Int? {
        if (names.isEmpty()) return null
        if (shuffled && history.size > 1) {
            history.removeAt(history.size - 1)  // take the current track off the end of the order
            index = history[history.size - 1]
            return index
        }
        if (index > 0) {
            index -= 1
            return index
        }
        return null
    }

    /**
     * Stand the session on a "stop after current" state the phone remembered from the last time it ran.
     *
     * A "once" is not restored - it is spent on the track it was set on, and there is no track that is the
     * current one at startup - and "off" is the state a session that was never asked is in. "Always" is the
     * one the person set and left on, and a phone that came back with it off is a phone that stopped
     * playing the tracks the person said to keep playing.
     */
    fun restoreStopAfter(state: StopAfter) {
        // A window writing down what the phone remembered does not get to arm a square a drive is standing
        // aside: what the window remembers is what the window last painted, and the square it painted during a
        // drive is off. The drive puts the person's own state back itself (see [putBackStopAfter]).
        if (stopAfterSetAside != null) return
        stopAfter = state
    }

    /**
     * Take the square off, for as long as a car's drive is playing, and keep the state that was on it.
     *
     * A person who left the square on and drove off did not arm it for the drive. "Always" is armed to save a
     * phone its own battery at the end of an evening's listening, "once" is armed to end on a named track, and
     * neither is a person asking the rest of a folder to stay silent half way into the drive. The car is the one
     * moment the app knows a drive is happening and knows the person cannot reach the phone to change it, so the
     * state is taken off for the length of the drive and put back by [putBackStopAfter] when the sound ends.
     *
     * False when there was nothing to take: a square already off keeps nothing, and a second car's arrival does
     * not overwrite the first - the state that comes back has to be the one the person left, and not "off".
     */
    fun setAsideStopAfter(): Boolean {
        if (stopAfterSetAside != null || stopAfter == StopAfter.OFF) return false
        stopAfterSetAside = stopAfter
        stopAfter = StopAfter.OFF
        return true
    }

    /**
     * Put back the state a drive took off the square, and say whether anything was put back.
     *
     * Nothing is, after a person pressed the square during the drive - they took the state in hand, and the
     * drive does not overrule the press they have just made (see [cycleStopAfter]).
     */
    fun putBackStopAfter(): Boolean {
        val kept = stopAfterSetAside ?: return false
        stopAfterSetAside = null
        stopAfter = kept
        return true
    }

    /**
     * Move to the next state in the Off -> Once -> Always -> Off cycle. A click is the person taking the
     * state in hand, which is the only way this state is ever chosen - and so the moment a drive loses its
     * claim on it: what they see is what they get a step on from, and during a drive what they see is off.
     */
    fun cycleStopAfter(): StopAfter {
        stopAfterSetAside = null
        val states = StopAfter.values()
        stopAfter = states[(stopAfter.ordinal + 1) % states.size]
        return stopAfter
    }

    /** What the state is, in the words the button shows and the status line says. */
    fun stopAfterWords(): String = when (stopAfter) {
        StopAfter.OFF -> PlaybackWords.stopAfterOff
        StopAfter.ONCE -> PlaybackWords.stopAfterOnce
        StopAfter.ALWAYS -> PlaybackWords.stopAfterAlways
    }

    /**
     * Is a track that has just ended the last one this session is going to start by itself?
     *
     * Calling this is what spends a "Once": the state that has just been used on the track that finished is
     * back to Off afterwards, exactly as the desktop's `_finish_stop_after_current` spends it. Read
     * [stopAfter] before calling this when the words to say depend on which state was armed.
     */
    fun shouldStopAfterCurrent(): Boolean = when (stopAfter) {
        StopAfter.OFF -> false
        StopAfter.ONCE -> {
            stopAfter = StopAfter.OFF
            true
        }
        StopAfter.ALWAYS -> true
    }
}

