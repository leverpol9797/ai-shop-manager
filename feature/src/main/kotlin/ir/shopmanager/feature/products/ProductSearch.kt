package ir.shopmanager.feature.products

/**
 * Pure search-box state for the products list, kept free of Android and Compose types
 * so the debounce rules are unit-testable on the JVM.
 *
 * The ViewModel owns the coroutine that waits [DEBOUNCE_MILLIS]; this object only decides
 * what the new query means:
 *  - blank query: clear the results and go back to the idle hint (nothing to search),
 *  - short non-blank query: keep the results but flag it as too short,
 *  - a query equal to the last executed one: nothing to do (no duplicate request),
 *  - anything else: the caller should search after the debounce delay.
 */
object ProductSearch {
    /** Quiet time after the last keystroke before a search runs. */
    const val DEBOUNCE_MILLIS: Long = 400L

    /** WooCommerce needs at least this many characters to match products sensibly. */
    const val MIN_QUERY_LENGTH: Int = 2

    /** What the ViewModel should do after a query change. */
    enum class Action {
        /** The query is blank: clear results and show the idle hint. */
        Clear,

        /** The query is shorter than [MIN_QUERY_LENGTH]: wait for more typing. */
        TooShort,

        /** The query was already searched: nothing to do. */
        Unchanged,

        /** Schedule a debounced search for this query. */
        Search,
    }

    /** Normalizes a raw text-field value (trim + collapse inner whitespace). */
    fun normalize(raw: String): String = raw.trim().replace(Regex("\\s+"), " ")

    /**
     * Decides what to do for [raw] given the [lastSearched] normalized query.
     * [lastSearched] is empty when nothing has been executed yet.
     */
    fun actionFor(raw: String, lastSearched: String): Action {
        val query = normalize(raw)
        return when {
            query.isEmpty() -> Action.Clear
            query.length < MIN_QUERY_LENGTH -> Action.TooShort
            query == normalize(lastSearched) -> Action.Unchanged
            else -> Action.Search
        }
    }
}
