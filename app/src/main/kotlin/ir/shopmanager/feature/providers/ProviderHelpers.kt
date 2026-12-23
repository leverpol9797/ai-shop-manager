package ir.shopmanager.feature.providers

/**
 * Pure helpers of the providers screen: key masking, model-list filtering and bulk toggling.
 * They live outside the composables so they can be unit-tested on the JVM without Compose
 * or Android. Secret keys never leave this file in full: [maskKey] is the only form the UI shows.
 */

/** Masked form of one saved key: «•••• 4f2a» (last four characters only, never the whole key). */
fun maskKey(apiKey: String): String {
    val clean = apiKey.trim()
    if (clean.isEmpty()) return ""
    // Short keys would be fully revealed by a last-4 tail; mask them entirely instead.
    if (clean.length <= 8) return "••••"
    return "•••• ${clean.takeLast(4)}"
}

/**
 * Filters the model names by [query] (case-insensitive substring). A blank query returns the
 * list unchanged; the input order is kept so the dialog shows the server's own ordering.
 */
fun filterModels(models: List<String>, query: String): List<String> {
    val q = query.trim()
    if (q.isEmpty()) return models
    return models.filter { it.contains(q, ignoreCase = true) }
}

/** One «انتخاب همه» / «غیر انتخاب همه» action: selects every model, or clears the selection. */
fun toggleAll(models: List<String>, checked: Boolean): Set<String> =
    if (checked) models.toSet() else emptySet()

/**
 * Applies one checkbox change to the selected set. Selecting keeps [models]' order (the set is
 * rendered against the full list anyway); the result never contains a name outside [models].
 */
fun toggleModel(models: List<String>, selected: Set<String>, model: String, checked: Boolean): Set<String> {
    if (model !in models) return selected
    return if (checked) selected + model else selected - model
}

/** Number of selected models that still exist in [models]; used for the dialog's «n از m» label. */
fun selectedCount(models: List<String>, selected: Set<String>): Int = models.count { it in selected }
