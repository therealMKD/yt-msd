// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// What a chain card's Wi-Fi press means, in words and nothing else.
package mkd.ytmsd.phone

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
     */
    fun pressFor(chainName: String, bound: String, network: String, hasLeave: Boolean): Press {
        if (network.isBlank()) return if (hasLeave) noName() else NeedsLeave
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
     */
    fun refused(chainName: String): Said = Said(
        title = NAMELESS_TITLE,
        message = "$chainName is left exactly as it is. A phone tells an app the name of the network it is " +
            "standing on only to an app it has let see its Wi-Fi, and this app asks for that leave and for " +
            "nothing else - it keeps no location and asks for no location. Press again to be asked once more, " +
            "or give the leave from this phone's own Settings, under this app's Permissions, Location. A " +
            "chain with no network written on it syncs on every network, which is what $chainName does now.",
    )

    /** The leave given and the name still nothing: what is missing is the phone's own location, not the leave. */
    private fun noName(): Said = Said(
        title = NAMELESS_TITLE,
        message = "This app has the leave it needs and the network's name is still nothing - which is what a " +
            "phone does while the phone's own location is switched off, because the name of the network a " +
            "phone is standing on says where the phone is. Switch this phone's location on and press again. " +
            "Nothing has changed on this chain: it goes on syncing on every network.",
    )

    private const val NAMELESS_TITLE = "This phone will not say its network's name"
}
