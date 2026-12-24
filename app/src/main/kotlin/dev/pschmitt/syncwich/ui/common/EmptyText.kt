package dev.pschmitt.syncwich.ui.common

/** What a screen without content says. */
data class EmptyText(val title: String, val subtitle: String, val isLoading: Boolean = false)

/**
 * Picks the text for a screen that has nothing to show. [empty] is only for content that is known
 * to be empty; [loaded] is null until the cache answered.
 */
fun emptyText(
    loaded: Boolean?,
    isRefreshing: Boolean,
    loading: String,
    notLoaded: EmptyText,
    empty: EmptyText,
): EmptyText =
    when {
        loaded == true -> empty
        loaded == null || isRefreshing ->
            EmptyText(loading, "Getting it from your Mealie server.", isLoading = true)
        else -> notLoaded
    }

/**
 * The banner above a screen's content. "Showing saved data" would be wrong for something that was
 * never loaded: with some content of its own (such as an item added offline) the banner says what
 * is missing, and without any [emptyText] already does.
 */
fun refreshBannerMessage(
    loaded: Boolean?,
    hasContent: Boolean,
    errorMessage: String?,
    notLoaded: String,
): String? =
    when {
        loaded != false -> errorMessage
        hasContent -> notLoaded
        else -> null
    }
