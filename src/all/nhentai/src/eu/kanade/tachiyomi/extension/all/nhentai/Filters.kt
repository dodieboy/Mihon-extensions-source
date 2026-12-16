package eu.kanade.tachiyomi.extension.all.nhentai

import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList

internal fun getFilters() = FilterList(
    Filter.Header("Separate terms with commas (,)"),
    Filter.Header("Prepend with dash (-) to exclude"),
    TermFilter("Tags", "tag"),
    TermFilter("Categories", "category"),
    TermFilter("Groups", "group"),
    TermFilter("Artists", "artist"),
    TermFilter("Parodies", "parody"),
    TermFilter("Characters", "character"),
    Filter.Header("Uploaded: units are h, d, w, m, y. Example: >20d"),
    RangeFilter("Uploaded", "uploaded"),
    Filter.Header("Pages. Example: >20"),
    RangeFilter("Pages", "pages"),
    Filter.Separator(),
    SortFilter(),
    OffsetFilter(),
    Filter.Header("Sort is ignored if favorites only"),
    FavoriteFilter(),
)

internal class TermFilter(name: String, private val prefix: String) : Filter.Text(name) {
    fun toTerms() = state.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map {
        val exclude = it.startsWith("-")
        "${if (exclude) "-" else ""}$prefix:\"${it.removePrefix("-").trim()}\""
    }
}

internal class RangeFilter(name: String, private val prefix: String) : Filter.Text(name) {
    fun toTerm() = state.trim().takeIf { it.isNotEmpty() }?.let { "$prefix:$it" }
}

internal class OffsetFilter : Filter.Text("Offset results by # pages")

internal class FavoriteFilter : Filter.CheckBox("Show favorites only", false)

internal class SortFilter :
    Filter.Select<String>(
        "Sort By",
        arrayOf("Recent", "Popular: All Time", "Popular: Month", "Popular: Week", "Popular: Today"),
    ) {
    fun toUriPart() = SORT_VALUES[state]

    private companion object {
        val SORT_VALUES = arrayOf("date", "popular", "popular-month", "popular-week", "popular-today")
    }
}
