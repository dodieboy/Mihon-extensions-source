package eu.kanade.tachiyomi.multisrc.mccms

import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import org.jsoup.nodes.Document

open class MCCMSFilter(
    name: String,
    values: Array<String>,
    private val queries: Array<String>,
    val isTypeQuery: Boolean = false,
) : Filter.Select<String>(name, values) {
    val query get() = queries[state]
}

class SortFilter : MCCMSFilter(Intl.sort, SORT_NAMES, SORT_QUERIES)
class WebSortFilter : MCCMSFilter(Intl.sort, SORT_NAMES, SORT_QUERIES_WEB)

private val SORT_NAMES get() = arrayOf(Intl.popular, Intl.latest, Intl.score)
private val SORT_QUERIES get() = arrayOf("order=hits", "order=addtime", "order=score")
private val SORT_QUERIES_WEB get() = arrayOf("order/hits", "order/addtime", "order/score")

class StatusFilter : MCCMSFilter(Intl.status, STATUS_NAMES, STATUS_QUERIES)
class WebStatusFilter : MCCMSFilter(Intl.status, STATUS_NAMES, STATUS_QUERIES_WEB)

private val STATUS_NAMES get() = arrayOf(Intl.all, Intl.ongoing, Intl.completed)
private val STATUS_QUERIES get() = arrayOf("", "serialize=连载", "serialize=完结")
private val STATUS_QUERIES_WEB get() = arrayOf("", "finish/1", "finish/2")

class GenreFilter(genres: List<Pair<String, String>>) {
    private val values = genres.map { it.first }.toTypedArray()
    private val queries = genres.map { it.second }.toTypedArray()

    private val apiQueries get() = queries.run {
        Array(size) { i -> "type[tags]=" + this[i] }.apply { this[0] = "" }
    }

    private val webQueries get() = queries.run {
        Array(size) { i -> "tags/" + this[i] }.apply { this[0] = "" }
    }

    val filter get() = MCCMSFilter(Intl.genreApi, values, apiQueries, isTypeQuery = true)
    val webFilter get() = MCCMSFilter(Intl.genreWeb, values, webQueries, isTypeQuery = true)
}

class RegionFilter(private val values: Array<String>, private val queries: Array<String>) {
    private val apiQueries get() = queries.run {
        Array(size) { i -> "type[class]=" + this[i] }.apply { this[0] = "" }
    }

    private val webQueries get() = queries.run {
        Array(size) { i -> "list/" + this[i] }.apply { this[0] = "" }
    }

    val filter get() = MCCMSFilter(Intl.regionApi, values, apiQueries, isTypeQuery = true)
    val webFilter get() = MCCMSFilter(Intl.regionWeb, values, webQueries, isTypeQuery = true)
}

class GenreData(hasCategoryPage: Boolean) {
    var status = if (hasCategoryPage) NOT_FETCHED else NO_DATA
    var genreFilter: GenreFilter? = null
    var regionFilter: RegionFilter? = null

    fun fetchGenres(source: HttpSource) {
        if (status != NOT_FETCHED) return
        status = FETCHING
        thread {
            try {
                val request = when (source) {
                    // Web sources parse listings whenever possible. They call this function for mobile pages.
                    is MCCMSWeb -> GET("${source.baseUrl.mobileUrl()}/category/", source.headers)

                    else -> GET("${source.baseUrl}/category/", pcHeaders)
                }
                val response = source.client.newCall(request).execute()
                parseGenres(response.asJsoup(), this)
            } catch (e: Exception) {
                status = NOT_FETCHED
                Log.e("MCCMS/${source.name}", "failed to fetch genres", e)
            }
        }
    }

    companion object {
        const val NOT_FETCHED = 0
        const val FETCHING = 1
        const val FETCHED = 2
        const val NO_DATA = 3
    }
}

internal fun parseGenres(document: Document, genreData: GenreData) {
    if (genreData.status == GenreData.FETCHED || genreData.status == GenreData.NO_DATA) return
    if ("/tags/" in document.location()) {
        genreData.status = GenreData.NOT_FETCHED
        return
    }

    val genres = document.select("a[href*=/tags/]")
    if (genres.isNotEmpty()) {
        val result = buildList(genres.size + 1) {
            add(Pair(Intl.all, ""))
            genres.mapTo(this) {
                val tagId = it.attr("href").substringAfterLast('/')
                Pair(it.text(), tagId)
            }
        }
        genreData.genreFilter = GenreFilter(
            values = result.map { it.first }.toTypedArray(),
            queries = result.map { it.second }.toTypedArray(),
        )
    }

    val regions = document.select("a[href*=/list/]")
    if (regions.isNotEmpty()) {
        val result = buildList(regions.size + 1) {
            add(Pair(Intl.all, ""))
            regions.mapTo(this) {
                val regionId = it.attr("href").substringAfterLast('/')
                Pair(it.text(), regionId)
            }
        }
        genreData.regionFilter = RegionFilter(
            values = result.map { it.first }.toTypedArray(),
            queries = result.map { it.second }.toTypedArray(),
        )
    }

    if (genreData.genreFilter == null && genreData.regionFilter == null) {
        // If neither is found, but the page has some elements, avoid marking as permanently NO_DATA if temporary
        val boxes = document.select(".cate-selector, .cy_list_l, .ticai, .stui-screen__list, .typebox")
        if (boxes.isEmpty()) {
            genreData.status = GenreData.NOT_FETCHED
        } else {
            genreData.status = GenreData.NO_DATA
        }
        return
    }
    genreData.status = GenreData.FETCHED
}

internal fun getFilters(genreData: GenreData): FilterList {
    val list = buildList(6) {
        if (Intl.lang == "zh") add(StatusFilter())
        add(SortFilter())
        if (genreData.status == GenreData.NO_DATA) return@buildList
        add(Filter.Separator())
        if (genreData.status == GenreData.FETCHED) {
            genreData.regionFilter?.let { add(it.filter) }
            genreData.genreFilter?.let { add(it.filter) }
        } else {
            add(Filter.Header(Intl.tapReset))
        }
    }
    return FilterList(list)
}

internal fun getWebFilters(genreData: GenreData): FilterList {
    val list = buildList(6) {
        add(Filter.Header(Intl.categoryWeb))
        add(WebStatusFilter())
        add(WebSortFilter())
        when (genreData.status) {
            GenreData.NO_DATA -> return@buildList
            GenreData.FETCHED -> {
                genreData.regionFilter?.let { add(it.webFilter) }
                genreData.genreFilter?.let { add(it.webFilter) }
            }
            else -> add(Filter.Header(Intl.tapReset))
        }
    }
    return FilterList(list)
}
