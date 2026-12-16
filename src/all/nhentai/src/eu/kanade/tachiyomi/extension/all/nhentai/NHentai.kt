package eu.kanade.tachiyomi.extension.all.nhentai

import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.model.FilterList
import keiyoushi.annotation.Source
import keiyoushi.network.Fetch
import keiyoushi.network.get
import keiyoushi.network.rateLimit
import keiyoushi.source.KeiSource
import keiyoushi.source.model.MangasPage
import keiyoushi.source.model.Page
import keiyoushi.source.model.SChapter
import keiyoushi.source.model.SManga
import keiyoushi.source.model.SMangaUpdate
import keiyoushi.utils.firstInstanceOrNull
import keiyoushi.utils.getPreferencesLazy
import keiyoushi.utils.parseAs
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import kotlin.time.Duration.Companion.minutes

@Source
abstract class NHentai :
    KeiSource(),
    ConfigurableSource {

    private val apiUrl get() = "$baseUrl/api/v2"

    private val languageTerm: String?
        get() = when (lang) {
            "en" -> "language:english"
            "ja" -> "language:japanese"
            "zh" -> "language:chinese"
            else -> null
        }

    private val languageTagId: Int?
        get() = when (lang) {
            "en" -> 12227
            "ja" -> 6346
            "zh" -> 29963
            else -> null
        }

    private val preferences by getPreferencesLazy()

    private val fullTitle get() = preferences.getString(TITLE_PREF, "full") == "full"

    // The tightest anonymous limit is 10 requests/min on /search.
    override fun OkHttpClient.Builder.configureClient(): OkHttpClient.Builder = rateLimit(10, 1.minutes) { it.encodedPath.startsWith("/api/") }
        .addInterceptor { chain ->
            val request = chain.request()
            val apiKey = preferences.getString(API_KEY_PREF, "")?.trim()
            if (apiKey.isNullOrEmpty() || !request.url.encodedPath.startsWith("/api/")) {
                chain.proceed(request)
            } else {
                chain.proceed(request.newBuilder().header("Authorization", "Key $apiKey").build())
            }
        }

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        ListPreference(screen.context).apply {
            key = TITLE_PREF
            title = "Display manga title as"
            entries = arrayOf("Full Title", "Short Title")
            entryValues = arrayOf("full", "short")
            summary = "%s"
            setDefaultValue("full")
        }.also(screen::addPreference)

        EditTextPreference(screen.context).apply {
            key = API_KEY_PREF
            title = "API Key"
            summary = "Optional: required for favorites. Generate one in your nhentai account settings."
            setDefaultValue("")
        }.also(screen::addPreference)
    }

    override suspend fun getPopularMangaList(page: Int): MangasPage = browse("popular", page)

    override suspend fun getLatestMangaList(page: Int): MangasPage = browse("date", page)

    // Only /galleries and /galleries/tagged accept per_page; /search is capped at 25.
    private suspend fun browse(sort: String, page: Int): MangasPage {
        val url = when {
            languageTagId != null -> "$apiUrl/galleries/tagged".toHttpUrl().newBuilder()
                .addQueryParameter("tag_id", languageTagId.toString())
                .addQueryParameter("sort", sort)
            sort == "date" -> "$apiUrl/galleries".toHttpUrl().newBuilder()
            else -> return search("", sort, page)
        }
            .addQueryParameter("per_page", "100")
            .addQueryParameter("page", page.toString())
            .build()
        return parseGalleries(client.get(url, Fetch.XHR), page)
    }

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage {
        query.toIntOrNull()?.let { id ->
            return MangasPage(listOf(fetchGallery(id.toString()).toSManga(fullTitle)), false)
        }

        val offsetPage = page + (filters.firstInstanceOrNull<OffsetFilter>()?.state?.toIntOrNull() ?: 0)

        if (filters.firstInstanceOrNull<FavoriteFilter>()?.state == true) {
            val url = "$apiUrl/favorites".toHttpUrl().newBuilder()
                .addQueryParameter("page", offsetPage.toString())
                .apply { if (query.isNotBlank()) addQueryParameter("q", query) }
                .build()
            val response = client.get(url, Fetch.XHR, ensureSuccess = false)
            if (response.code == 401) {
                response.close()
                throw IOException("Add your API key in Settings to view favorites")
            }
            return parseGalleries(response, offsetPage)
        }

        val terms = listOfNotNull(query.trim(), languageTerm) +
            filters.filterIsInstance<TermFilter>().flatMap { it.toTerms() } +
            filters.filterIsInstance<RangeFilter>().mapNotNull { it.toTerm() }
        val sort = filters.firstInstanceOrNull<SortFilter>()?.toUriPart() ?: "date"

        return search(terms.filter { it.isNotEmpty() }.joinToString(" "), sort, offsetPage)
    }

    private suspend fun search(query: String, sort: String, page: Int): MangasPage {
        val url = "$apiUrl/search".toHttpUrl().newBuilder()
            .addQueryParameter("query", query.ifEmpty { "\"\"" })
            .addQueryParameter("sort", sort)
            .addQueryParameter("page", page.toString())
            .build()
        return parseGalleries(client.get(url, Fetch.XHR), page)
    }

    private fun parseGalleries(response: Response, page: Int): MangasPage {
        val dto = response.parseAs<PaginatedDto>()
        return MangasPage(dto.toSMangaList(fullTitle), page < dto.numPages)
    }

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        if (url.host != baseUrl.toHttpUrl().host || url.pathSegments.firstOrNull() != "g") return null
        val id = url.pathSegments.getOrNull(1)?.toIntOrNull() ?: return null
        return fetchGallery(id.toString()).toSManga(fullTitle)
    }

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        val gallery = fetchGallery(manga.url.galleryId())
        return SMangaUpdate(gallery.toSManga(fullTitle), listOf(gallery.toSChapter()))
    }

    override fun getMangaUrl(manga: SManga) = "$baseUrl/g/${manga.url.galleryId()}/"

    override fun getChapterUrl(chapter: SChapter) = "$baseUrl/g/${chapter.url.galleryId()}/"

    override suspend fun getPageList(chapter: SChapter): List<Page> = fetchGallery(chapter.url.galleryId()).imageUrls()
        .mapIndexed { index, url -> Page(index, imageUrl = url) }

    private suspend fun fetchGallery(id: String) = client.get("$apiUrl/galleries/$id", Fetch.XHR).parseAs<GalleryDto>()

    // Accepts both a bare id and the "/g/<id>/" paths stored by earlier versions.
    private fun String.galleryId() = trim('/').substringAfterLast('/')

    override fun getFilterList(data: JsonElement?) = getFilters()

    private companion object {
        const val TITLE_PREF = "Display manga title as:"
        const val API_KEY_PREF = "API Key"
    }
}
