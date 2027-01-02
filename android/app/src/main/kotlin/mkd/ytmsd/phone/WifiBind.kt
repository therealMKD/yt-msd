// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// What a chain card's Wi-Fi press means, in words and nothing else.
package mkd.ytmsd.phone

/**
 * The leave a phone is asked for before it will name the network it is standing on, and where a person
 * gives it instead.
 * Android 13 took the name of the network out of location and put it under the phone's nearby devices; an
 * older phone files it under location, and on that phone the name really is a sentence about where the
 * phone is. The two are not alternatives, though, and a modern phone has been measured answering on only
 * one of them: given the nearby leave, standing on a network with its Wi-Fi on and nothing refused, it
 * answered `<unknown ssid>` until location was given to it too, and then named the network (see
 * MainActivity.wifiLeavesThisPhoneAsksFor).
 * Which place a sentence names belongs to the phone and to what is still outstanding on it, because a
 * person sent to change a switch their phone has never heard of learns nothing from being sent.
 */
enum class WifiLeave(val settingsUnder: String) {
    /** Android 13 and newer: a phone's Wi-Fi network names ride under its nearby devices. */
    NEARBY("Nearby devices"),

    /**
     * The name is filed under the phone's location. Android 12 and older mean that plainly, and it holds
     * on a modern phone too: one that had been given the nearby-devices leave named its network from here
     * the moment it was given this leave as well.
     */
    LOCATION("Location"),
}

/** The words and the shape of a chain card's Wi-Fi press, worked out from the chain and the network. */
object WifiBind {

    /** A chain with no network written on it, pressed. */
    const val BIND_LABEL = "Bind Wi-Fi"

    /** A chain with a network written on it, pressed again - the same ask, about the network it is on now. */
    const val REBIND_LABEL = "Rebind Wi-Fi"

    /** The press that shows up beside a bound chain's Wi-Fi press, and only beside a bound chain's. */
    const val UNBIND_LABEL = "Unbind Wi-Fi"

    /** What a card's Wi-Fi press comes to, on this chain, on this network, at this moment. */
    sealed interface Press

    /** A press with a yes and a no in it, in the words the press asks them in. */
    data class Ask(val title: String, val question: String, val yes: String) : Press

    /** A press with nothing to say yes to, and the sentence that says why there is not. */
    data class Said(val title: String, val message: String) : Press

    /** A press that cannot be asked until the phone has been asked, which the window does and then asks again. */
    object NeedsLeave : Press

    /**
     * What pressing a chain's Wi-Fi press means.
     * [chainName] is what the card calls the chain, [bound] is the network already written on the
     * chain - empty for none - and [network] is the name the phone reads for the network it is
     * standing on right now, empty when the phone will not say it.
     * [hasLeave] is whether this app has been given the leave [leave] names, and [wifiOn] is whether
     * this phone's Wi-Fi is switched on at all: a phone with its Wi-Fi off has no network to name and
     * is helped by nothing but turning it on, so it is not answered with a sentence about a permission.
     */
    fun pressFor(
        chainName: String,
        bound: String,
        network: String,
        hasLeave: Boolean,
        wifiOn: Boolean,
        leave: WifiLeave,
    ): Press {
        if (network.isBlank()) {
            // Three different reasons a phone has no name to give, and only one of them is something the
            // person can do something about in the Settings app - so which of them it is decides what the
            // press says.
            return when {
                !hasLeave -> NeedsLeave
                !wifiOn -> wifiOff(chainName)
                else -> noName(leave)
            }
        }
        if (bound.isBlank()) {
            return Ask(
                title = "Sync $chainName on $network only?",
                question = "Yes puts this chain's timed syncs on $network: a sync this phone starts on its " +
                    "own runs only while the phone is standing on that network, and the card says so when it " +
                    "is not. A Force Sync pressed on the card runs on any network. No changes nothing - the " +
                    "chain goes on syncing on every network, as it does now.",
                yes = "Bind",
            )
        }
        if (SyncGate.ssidMatches(bound, network)) {
            return Said(
                title = "$chainName is already on $network",
                message = "Nothing to change: its timed syncs run while this phone is on $network, and a " +
                    "Force Sync pressed on the card runs on any network. $UNBIND_LABEL on the card takes the " +
                    "network off the chain, and the chain syncs on every network again.",
            )
        }
        return Ask(
            title = "Put $chainName on $network instead of $bound?",
            question = "This chain's timed syncs run on $bound now. Yes moves them to $network - the network " +
                "this phone is standing on - and forgets $bound. A Force Sync pressed on the card runs on any " +
                "network either way. No leaves the chain on $bound.",
            yes = "Replace",
        )
    }

    /**
     * What to say when the phone has been asked for its Wi-Fi and has been told no.
     * It is a press answered with words and not with a second box: the phone has answered that box
     * already, and a phone that has been told no twice stops putting it in front of a person at all.
     * The place a person can give the leave by hand is named as this phone's Android names it.
     */
    fun refused(chainName: String, leave: WifiLeave): Said = Said(
        title = NAMELESS_TITLE,
        message = "$chainName is left exactly as it is. A phone tells an app the name of the network it is " +
            "standing on only to an app it has let see its Wi-Fi, and this app asks for that leave and for " +
            "nothing else - it keeps no record of where the phone is, and asks nothing of its location but " +
            "the name of the network the phone is standing on. Press again to be asked once more, " +
            "or give the leave from this phone's own Settings, under this app's Permissions, " +
            "${leave.settingsUnder}. A chain with no network written on it syncs on every network, which is " +
            "what $chainName does now.",
    )

    /**
     * Every leave given, this phone's Wi-Fi on, and the network's name still nothing.
     * What is missing from the phone is not a leave, and what is worth saying about it differs by the
     * phone: an older one is most likely short of its own location switch, because that is where that
     * Android files a network's name and the leave is worth nothing while the switch is off; a newer one
     * is most likely not joined to a network at all, or joined to one that keeps its name to itself.
     * Neither sentence asks for another leave, because the leaves this phone was asked for cover the name
     * on that Android already.
     */
    private fun noName(leave: WifiLeave): Said = Said(
        title = NAMELESS_TITLE,
        message = if (leave == WifiLeave.LOCATION) {
            "This app has the leave it needs and the network's name is still nothing - which is what a " +
                "phone does while the phone's own location is switched off, because the name of the network " +
                "a phone is standing on says where the phone is. Switch this phone's location on and press " +
                "again. Nothing has changed on this chain: it goes on syncing on every network."
        } else {
            "This app has the leave it needs and this phone's Wi-Fi is on, and the network's name is still " +
                "nothing - which is what a phone does while it is not joined to a network at all, or while " +
                "the network it is joined to keeps its name to itself. Check this phone is joined to the " +
                "network it means to be, and press again. Nothing has changed on this chain: it goes on " +
                "syncing on every network."
        },
    )

    /** This phone's Wi-Fi is switched off, so there is no network here for it to name. */
    private fun wifiOff(chainName: String): Said = Said(
        title = "This phone's Wi-Fi is switched off",
        message = "There is no network for this phone to name while its Wi-Fi is switched off, and a " +
            "network this phone is not standing on is not one a chain can be put on. Turn this phone's " +
            "Wi-Fi on, stand it on the network, and press again. Nothing has changed on $chainName: it " +
            "goes on syncing on every network.",
    )

    private const val NAMELESS_TITLE = "This phone will not say its network's name"
}
