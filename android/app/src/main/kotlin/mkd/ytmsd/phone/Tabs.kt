// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The tabs the player page is built out of.
package mkd.ytmsd.phone

/**
 * One tab on the player page.
 * [key] is the chain's own key (`PhoneChain.key` - one code on two machines is two chains) for a chain
 * tab, and [PlayerTabs.SEARCH_KEY] for the search tab.
 */
data class PlayerTab(val key: String, val label: String, val isSearch: Boolean = false)

object PlayerTabs {

    /**
     * The tab that is not a chain.
     * Not a chain key, so it cannot collide with one: a chain key is `ip:port:code`, and that shape
     * has colons in it.
     */
    const val SEARCH_KEY = "youtube-search"

    /** The name the plan uses for the feature the tab stands in for. */
    const val SEARCH_LABEL = "YouTube search"

    /**
     * The tabs, in the order the window shows them: the chains in the order the cards are in, and the
     * search tab last, where a person looking for something that is not on a PC would look.
     */
    fun tabsFor(chains: List<PhoneChain>): List<PlayerTab> =
        chains.map { tabFor(it) } + PlayerTab(SEARCH_KEY, SEARCH_LABEL, isSearch = true)

    /**
     * The tabs in the order [order] names them, with any tab [order] does not name left in its default
     * place behind them.
     * The tabs are the chains, and the chains arrive in the order the cards are in; a person who drags
     * the tabs into a different order has a tab order the chain list does not say.
     */
    fun orderedTabs(tabs: List<PlayerTab>, order: List<String>): List<PlayerTab> {
        if (order.isEmpty()) return tabs
        val byKey = tabs.associateBy { it.key }
        val dragged = order.mapNotNull { byKey[it] }
        val placed = dragged.map { it.key }.toSet()
        return dragged + tabs.filterNot { it.key in placed }
    }

    /**
     * The player's tabs, ordered by how recently each chain's files were last played.
     * The chain played most recently comes first; the chains never played come after, in the order the
     * cards are in.
     */
    fun orderByRecency(chains: List<PhoneChain>, pinned: List<String>): List<PlayerTab> {
        val byKey = chains.associateBy { it.key }
        val pinnedTabs = pinned.mapNotNull { byKey[it] }.map { tabFor(it) }
        val pinnedSet = pinned.toSet()
        val recency = chains.filterNot { it.key in pinnedSet }
            .sortedWith(compareByDescending<PhoneChain> { it.lastPlayedAt })
            .map { tabFor(it) }
        val orderedChains = pinnedTabs + recency
        val search = PlayerTab(SEARCH_KEY, SEARCH_LABEL, isSearch = true)
        return if (orderedChains.isEmpty()) listOf(search)
        else listOf(orderedChains[0], search) + orderedChains.drop(1)
    }

    fun tabFor(chain: PhoneChain): PlayerTab = PlayerTab(chain.key, labelFor(chain))

    /**
     * The tab's caption: the phone's own name for the chain, the host's name when the person never typed
     * one, and the code when there is no name at all - the same three choices the chain card's title
     * makes (`cardView` in `MainActivity`).
     */
    fun labelFor(chain: PhoneChain): String =
        chain.name.ifEmpty { chain.hostChainName.ifEmpty { chain.code } }

    /**
     * The chain a tab names, out of the chains the phone has.
     * Null is the search tab, and a tab whose chain has been deleted - both of which are the player
     * page having no chain to show.
     */
    fun chainFor(key: String?, chains: List<PhoneChain>): PhoneChain? =
        chains.firstOrNull { it.key == key }

    /** Is this the search tab? Null is no tab at all, which is what a player page with nothing chosen is. */
    fun isSearch(key: String?): Boolean = key == SEARCH_KEY
}

/** The rows the search tab shows. */
/** The words the search tab shows before a search, and when a search found nothing. */
object SearchTab {

    val rows: List<String> get() = prompt()

    /** What the tab says with nothing typed yet. */
    fun prompt(): List<String> = listOf(
        "Type a search in the box and press Search. The phone asks YouTube itself - no PC, no yt-dlp.",
        "Tap a row to play it. The request shape lives in a script the phone updates with adb push.",
    )

    /** What the tab says when a search answered empty. */
    fun noResults(): List<String> = listOf("No YouTube results.")
}

/**
 * The rule the player page's search field filters a tab's rows by.
 * Typing narrows the rows to the ones whose name contains what was typed, without regard to case and
 * with no need to press enter - the match is a plain substring.
 */
object TrackFilter {
    fun matches(label: String, query: String): Boolean =
        query.isEmpty() || label.contains(query, ignoreCase = true)
}
