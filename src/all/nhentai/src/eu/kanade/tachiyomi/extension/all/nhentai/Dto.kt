package eu.kanade.tachiyomi.extension.all.nhentai

import keiyoushi.source.model.SChapter
import keiyoushi.source.model.SManga
import keiyoushi.source.model.UpdateStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private val shortenTitleRegex = Regex("""(\[[^]]*]|[({][^)}]*[)}])""")

private fun String.displayTitle(fullTitle: Boolean) = if (fullTitle) this else replace(shortenTitleRegex, "").trim()

// Shards come from /api/v2/cdn; picking by id keeps a gallery's URLs stable across requests.
private fun thumbUrl(id: Int, path: String) = "https://t${id % 4 + 1}.nhentai.net/$path"

private fun imageUrl(id: Int, path: String) = "https://i${id % 4 + 1}.nhentai.net/$path"

@Serializable
class PaginatedDto(
    private val result: List<GalleryItemDto>,
    @SerialName("num_pages") val numPages: Int,
) {
    fun toSMangaList(fullTitle: Boolean) = result.filterNot { it.blacklisted }.map { it.toSManga(fullTitle) }
}

@Serializable
class GalleryItemDto(
    private val id: Int,
    @SerialName("english_title") private val englishTitle: String,
    private val thumbnail: String,
    val blacklisted: Boolean = false,
) {
    fun toSManga(fullTitle: Boolean) = SManga(
        url = id.toString(),
        title = englishTitle.displayTitle(fullTitle),
        thumbnailUrl = thumbUrl(id, thumbnail),
    )
}

@Serializable
class GalleryDto(
    private val id: Int,
    private val title: TitleDto,
    private val thumbnail: ImageDto,
    @SerialName("upload_date") private val uploadDate: Long,
    private val tags: List<TagDto>,
    private val pages: List<ImageDto>,
    @SerialName("num_pages") private val numPages: Int,
    @SerialName("num_favorites") private val numFavorites: Long,
) {
    fun toSManga(fullTitle: Boolean) = SManga(
        url = id.toString(),
        title = title.english.displayTitle(fullTitle),
        thumbnailUrl = thumbUrl(id, thumbnail.path),
        author = tagNames("artist"),
        artist = tagNames("group"),
        status = SManga.Status.COMPLETED,
        description = description(),
        genre = tags.filter { it.type == "tag" || it.type == "category" }.joinToString { it.name },
        updateStrategy = UpdateStrategy.ONLY_FETCH_ONCE,
    )

    fun toSChapter() = SChapter(
        url = id.toString(),
        name = "Chapter",
        scanlator = tagNames("group"),
        dateUpload = uploadDate * 1000,
    )

    fun imageUrls() = pages.map { imageUrl(id, it.path) }

    private fun tagNames(type: String) = tags.filter { it.type == type }.joinToString { it.name }.takeIf { it.isNotEmpty() }

    private fun description() = buildString {
        title.japanese?.let { appendLine(it).appendLine() }
        appendLine("Pages: $numPages").appendLine()
        appendLine("Favorited by: $numFavorites").appendLine()
        tags.groupBy { it.type }.forEach { (type, list) ->
            appendLine("${type.replaceFirstChar { it.uppercase() }}: ${list.joinToString { it.name }}").appendLine()
        }
    }.trim()
}

@Serializable
class TitleDto(
    val english: String,
    val japanese: String? = null,
)

@Serializable
class ImageDto(
    val path: String,
)

@Serializable
class TagDto(
    val type: String,
    val name: String,
)
