// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The tabs the player page is built out of. A phone has chains, and the desktop puts a chain's files in
// one folder per chain (`ChainSync`, and `folderFor` in `PhoneSync`); a phone with three PCs on the
// screen and one undifferentiated list of files is a phone whose player does not say which machine a
// file came from. So the player has one tab per chain, in the order the chain cards are in, and the tab
// that is not a feature yet: YouTube search.
//
// The search tab is in this list and not a button on the header because it is the same kind of thing a
// chain tab is - a place the player page can be - and the plan (`feature-android-client-2026-11-26.md`,
// milestones M2 and M3) has it answering the PC's yt-dlp and the PC's filters. It is a placeholder in
// this build, and it says so on the page it opens.
//
// The rules are here, in plain Kotlin with no views in them, for the same reason `PlayQueue` and
// `ChainSync` are: the window should be a reader of them, and a check should be able to drive them
// without a window.
package mkd.ytmsd.phone

/**
 * One tab on the player page.
 *
 * [key] is the chain's own key (`PhoneChain.key` - one code on two machines is two chains) for a chain
 * tab, and [PlayerTabs.SEARCH_KEY] for the search tab. The key, and not the label, is what the window
 * and the view-model hand each other: two chains can be called by the same name by the person who typed
 * them, and a tab picked by its name would pick the first of them.
 */
data class PlayerTab(val key: String, val label: String, val isSearch: Boolean = false)

object PlayerTabs {

    /** The tab that is not a chain. Not a chain key, so it cannot collide with one: a chain key is
     *  `ip:port:code`, and that shape has colons in it. */
    const val SEARCH_KEY = "youtube-search"

    /** The name the plan uses for the feature the tab stands in for. */
    const val SEARCH_LABEL = "YouTube search"

    /** The tabs, in the order the window shows them: the chains in the order the cards are in, and the
     *  search tab last, where a person looking for something that is not on a PC would look. */
    fun tabsFor(chains: List<PhoneChain>): List<PlayerTab> =
        chains.map { tabFor(it) } + PlayerTab(SEARCH_KEY, SEARCH_LABEL, isSearch = true)

    /**
     * The tabs in the order [order] names them, with any tab [order] does not name left in its default
     * place behind them.
     *
     * The tabs are the chains, and the chains arrive in the order the cards are in; a person who drags the
     * tabs into a different order has a tab order the chain list does not say. This puts the tabs in the
     * order the person dragged them to and keeps every tab that is not in that order - a chain added since
     * the last drag, a search tab - in the default order behind what was dragged. An order the store never
     * held is the empty list, which leaves the tabs in the order the cards are in.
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
     *
     * The chain played most recently comes first; the chains never played come after, in the order the
     * cards are in. The YouTube search tab is pinned at the second place - the first place belongs to the
     * chain you just played, and a person looking for something not on a PC looks in the place after it.
     *
     * A tab pinned with a long press overrides recency: the pinned tabs come first, in the order they
     * were pinned, and recency orders only the tabs left behind them.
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

    /** The tab's caption: the phone's own name for the chain, the host's name when the person never
     *  typed one, and the code when there is no name at all - the same three choices the chain card's
     *  title makes (`cardView` in `MainActivity`). */
    fun labelFor(chain: PhoneChain): String =
        chain.name.ifEmpty { chain.hostChainName.ifEmpty { chain.code } }

    /** The chain a tab names, out of the chains the phone has. Null is the search tab, and a tab whose
     *  chain has been deleted - both of which are the player page having no chain to show. */
    fun chainFor(key: String?, chains: List<PhoneChain>): PhoneChain? =
        chains.firstOrNull { it.key == key }

    /** Is this the search tab? Null is no tab at all, which is what a player page with nothing chosen is. */
    fun isSearch(key: String?): Boolean = key == SEARCH_KEY
}

/**
 * The rows the search tab shows.
 *
 * The tab is the plan's next two milestones and not this build: M2 is a phone asking the PC's yt-dlp to
 * resolve a YouTube link and playing what it answers with, M3 is a search that runs on the PC's filters,
 * history and tags so that the phone and the desktop answer the same query the same way
 * (`feature-android-client-2026-11-26.md`). A tab that shows a search box with nothing behind it is a
 * control that lies, so this tab says what is coming, in the plan's own words.
 */
/**
 * The words the search tab shows before a search, and when a search found nothing.
 *
 * The tab used to be the plan's M2/M3 placeholder - words and no feature. The feature is here now: the
 * phone searches YouTube itself, through the extractor script, with no PC and no yt-dlp. These are the
 * lines the tab shows before the first search and when a search answers empty; a real search replaces
 * them with the rows it found.
 */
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
 *
 * Typing narrows the rows to the ones whose name contains what was typed, without regard to case and with
 * no need to press enter - the match is a plain substring. An empty query keeps every row, so closing the
 * search shows the whole tab again.
 */
object TrackFilter {
    fun matches(label: String, query: String): Boolean =
        query.isEmpty() || label.contains(query, ignoreCase = true)
}
