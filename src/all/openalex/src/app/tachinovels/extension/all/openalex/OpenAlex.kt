package app.tachinovels.extension.all.openalex

import app.tachinovels.source.ConfigurableSource
import app.tachinovels.source.SourcePreference
import app.tachinovels.source.model.ChapterContent
import app.tachinovels.source.model.DocumentFormat
import app.tachinovels.source.model.Filter
import app.tachinovels.source.model.FilterList
import app.tachinovels.source.model.SChapter
import app.tachinovels.source.model.SWork
import app.tachinovels.source.model.WorkKind
import app.tachinovels.source.model.WorkStatus
import app.tachinovels.source.model.WorksPage
import app.tachinovels.source.online.HttpSource
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Locale
import java.util.TimeZone

/**
 * OpenAlex (https://openalex.org): an open index of research in every field. Only works with a
 * free, legal PDF are listed. Each open copy (the publisher's, a repository's, a preprint server's)
 * is a separate file, so if one site refuses the download another can be tried.
 *
 * Without an API key OpenAlex gives each network a small free daily allowance: plenty of browsing,
 * about a hundred searches. Looking up a single paper is free. A free key of your own (openalex.org)
 * raises that tenfold: set it in the source's settings.
 */
class OpenAlex : HttpSource(), ConfigurableSource {
    override val name = "OpenAlex"
    override val lang = "all"
    override val baseUrl = "https://api.openalex.org"
    override val kind = WorkKind.PAPER
    override val supportsLatest = true

    override fun preferenceItems() = listOf(
        SourcePreference.Text(
            KEY_API, "API key",
            "Optional. Without one, everyone on your network shares a small daily allowance. Get a free key at openalex.org/settings/api.",
            secret = true,
        ),
        SourcePreference.Select(
            KEY_POPULAR, "Popular shows",
            entries = listOf("3" to "Most cited, last 3 years", "10" to "Most cited, last 10 years", "0" to "Most cited of all time"),
            default = "3",
        ),
    )

    private val apiKey get() = preferences.getString(KEY_API, "").trim()

    /** Adds the API key, when there is one, to a request. */
    private fun keyed(url: String) = if (apiKey.isEmpty()) url else url.toHttpUrl().newBuilder().addQueryParameter("api_key", apiKey).build().toString()

    override suspend fun getPopularWorks(page: Int): WorksPage {
        // Recent years by default: all-time lists are decades-old methods papers.
        val years = preferences.getString(KEY_POPULAR, "3").toLongOrNull() ?: 3
        val since = if (years > 0) listOf("from_publication_date:${LocalDate.now().minusYears(years)}") else emptyList()
        return list(page, null, "cited_by_count:desc", since)
    }

    override suspend fun getLatestUpdates(page: Int) =
        // Some works carry future dates (the issue they will appear in): leave those out.
        list(page, null, "publication_date:desc", listOf("to_publication_date:${LocalDate.now()}"))

    override suspend fun getSearchWorks(page: Int, query: String, filters: FilterList): WorksPage {
        var sort: String? = null
        val extra = mutableListOf<String>()
        filters.forEach {
            when (it) {
                is SortFilter -> sort = SortFilter.KEYS[it.state]
                is TypeFilter -> TypeFilter.KEYS[it.state]?.let { t -> extra += "type:$t" }
                is YearFilter -> it.state.trim().takeIf { y -> y.matches(Regex("\\d{4}(-\\d{4})?")) }?.let { y -> extra += "publication_year:$y" }
                else -> {}
            }
        }
        val q = query.trim().ifEmpty { null }
        // With no words to rank by, relevance means nothing: show the most cited.
        return list(page, q, sort ?: if (q == null) "cited_by_count:desc" else null, extra)
    }

    override fun getFilterList() = FilterList(SortFilter(), TypeFilter(), YearFilter())

    override suspend fun getWorkDetails(work: SWork): SWork =
        toWork(JSONObject(fetchString(keyed("$baseUrl/works/${id(work)}"))))

    override suspend fun getChapterList(work: SWork): List<SChapter> =
        chapters(JSONObject(fetchString(keyed("$baseUrl/works/${id(work)}?select=publication_date,best_oa_location,locations"))))

    override suspend fun getChapterContent(chapter: SChapter): ChapterContent =
        ChapterContent.Document(chapter.url, DocumentFormat.PDF)

    override fun getWorkUrl(work: SWork) = "https://openalex.org/works/${id(work)}"

    private fun id(work: SWork) = work.url.removePrefix("/")

    private suspend fun list(page: Int, query: String?, sort: String?, extra: List<String>): WorksPage {
        val url = "$baseUrl/works".toHttpUrl().newBuilder()
            .addQueryParameter("filter", (BASE_FILTERS + extra).joinToString(","))
            .apply { query?.let { addQueryParameter("search", it) } }
            .apply { sort?.let { addQueryParameter("sort", it) } }
            .addQueryParameter("per_page", PAGE_SIZE.toString())
            .addQueryParameter("page", page.toString())
            .addQueryParameter("select", LIST_FIELDS)
            .apply { if (apiKey.isNotEmpty()) addQueryParameter("api_key", apiKey) }
            .build().toString()
        val json = JSONObject(fetchString(url))
        val results = json.getJSONArray("results")
        val count = json.optJSONObject("meta")?.optInt("count") ?: 0
        val works = (0 until results.length()).map { toWork(results.getJSONObject(it)) }
        // OpenAlex pages by number only up to the first 10,000 results.
        return WorksPage(works, page * PAGE_SIZE < minOf(count, 10_000))
    }

    companion object {
        const val PAGE_SIZE = 25
        private const val KEY_API = "api_key"
        private const val KEY_POPULAR = "popular_years"
        /** Open access with a PDF link, and not retracted. */
        private val BASE_FILTERS = listOf("is_oa:true", "has_pdf_url:true", "is_retracted:false", "is_paratext:false")
        private const val LIST_FIELDS = "id,doi,display_name,publication_year,authorships,primary_location,type,cited_by_count," +
            "primary_topic,keywords,open_access,best_oa_location"

        internal fun toWork(o: JSONObject): SWork {
            val id = o.getString("id").substringAfterLast('/')
            val title = Html.strip(o.optString("display_name").ifEmpty { o.optString("title") }).ifEmpty { "Untitled" }
            val authors = o.optJSONArray("authorships").objects().mapNotNull { a ->
                a.optJSONObject("author")?.optString("display_name")?.ifEmpty { null } ?: a.optString("raw_author_name").ifEmpty { null }
            }
            val year = o.optInt("publication_year").takeIf { it > 0 }?.toString()
            val doi = o.optString("doi").ifEmpty { null }?.removePrefix("https://doi.org/")
            val venue = o.optJSONObject("primary_location")?.optJSONObject("source")?.optString("display_name")?.ifEmpty { null }
            val type = o.optString("type").ifEmpty { null }
            val cited = o.optInt("cited_by_count")
            val license = o.optJSONObject("best_oa_location")?.optString("license")?.ifEmpty { null }
            val abstract = o.optJSONObject("abstract_inverted_index")?.let(::abstract)
            val topic = o.optJSONObject("primary_topic")
            val subjects = buildList {
                topic?.optJSONObject("field")?.optString("display_name")?.ifEmpty { null }?.let(::add)
                topic?.optJSONObject("subfield")?.optString("display_name")?.ifEmpty { null }?.let(::add)
                o.optJSONArray("keywords").objects().mapNotNull { it.optString("display_name").ifEmpty { null } }.forEach(::add)
            }.distinct()
            val shownAuthors = if (authors.size > 12) authors.take(10) + "and ${authors.size - 10} more" else authors
            return SWork(
                url = "/$id",
                title = title,
                author = shownAuthors.joinToString(", ").ifEmpty { null },
                description = listOfNotNull(
                    abstract,
                    listOfNotNull(venue, year).joinToString(", ").ifEmpty { null },
                    if (cited > 0) "Cited by $cited" else null,
                    license?.let { "Licence: ${licenseName(it)}" },
                ).joinToString("\n\n").ifEmpty { null },
                genre = subjects.joinToString(", ").ifEmpty { null },
                status = WorkStatus.COMPLETED,
                kind = if (type == "book") WorkKind.BOOK else WorkKind.PAPER,
                doi = doi,
                citation = bibtex(id, title, authors, year, doi, venue, type),
                initialized = o.has("abstract_inverted_index"),
            )
        }

        /** One file per open copy with a PDF, the best first. */
        internal fun chapters(o: JSONObject): List<SChapter> {
            val date = parseDate(o.optString("publication_date"))
            val locations = listOfNotNull(o.optJSONObject("best_oa_location")) + o.optJSONArray("locations").objects()
            val seen = HashSet<String>()
            return locations.filter { it.optBoolean("is_oa", true) }.mapNotNull { l ->
                val pdf = l.optString("pdf_url").ifEmpty { null } ?: return@mapNotNull null
                if (!pdf.startsWith("http") || !seen.add(pdf)) return@mapNotNull null
                val where = l.optJSONObject("source")?.optString("display_name")?.ifEmpty { null } ?: hostOf(pdf)
                SChapter(url = pdf, name = "${versionName(l.optString("version"))} · $where", dateUpload = date, scanlator = "PDF")
            }.mapIndexed { i, c -> c.copy(chapterNumber = (i + 1).toFloat()) }
        }

        private fun versionName(v: String) = when (v) {
            "publishedVersion" -> "Published version"
            "acceptedVersion" -> "Accepted manuscript"
            "submittedVersion" -> "Preprint"
            else -> "PDF"
        }

        private fun hostOf(url: String) = runCatching { url.toHttpUrl().host.removePrefix("www.") }.getOrDefault("PDF")

        private fun licenseName(l: String) = when {
            l.startsWith("cc-") || l == "cc0" -> l.uppercase().replace("CC-", "CC ").replace('-', ' ')
            l == "public-domain" -> "Public domain"
            l.startsWith("publisher-specific") -> "Publisher's own open licence"
            else -> l.replace('-', ' ')
        }

        /** OpenAlex stores abstracts as word → positions, for legal reasons: put the words back in order. */
        internal fun abstract(index: JSONObject): String? {
            val words = sortedMapOf<Int, String>()
            index.keys().forEach { w -> val pos = index.getJSONArray(w); for (i in 0 until pos.length()) words[pos.getInt(i)] = w }
            return words.values.joinToString(" ").let(Html::strip).ifEmpty { null }
        }

        private fun bibtex(id: String, title: String, authors: List<String>, year: String?, doi: String?, venue: String?, type: String?): String {
            val key = (authors.firstOrNull()?.substringAfterLast(' ')?.lowercase()?.filter(Char::isLetter)?.ifEmpty { null } ?: "openalex") + (year ?: "")
            val kind = when (type) {
                "book" -> "book"
                "book-chapter" -> "incollection"
                "preprint" -> "misc"
                "dissertation" -> "phdthesis"
                else -> "article"
            }
            return buildString {
                appendLine("@$kind{$key,")
                appendLine("  title = {$title},")
                if (authors.isNotEmpty()) appendLine("  author = {${authors.joinToString(" and ")}},")
                venue?.let { appendLine(if (kind == "article") "  journal = {$it}," else "  publisher = {$it},") }
                year?.let { appendLine("  year = {$it},") }
                doi?.let { appendLine("  doi = {$it},") }
                append("  url = {").append(doi?.let { "https://doi.org/$it" } ?: "https://openalex.org/works/$id").appendLine("}")
                append("}")
            }
        }

        private fun parseDate(s: String): Long = runCatching {
            SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(s)!!.time
        }.getOrDefault(0L)

        private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
    }

    private class SortFilter : Filter.Select<String>("Sort", arrayOf("Relevance", "Newest", "Most cited")) {
        companion object { val KEYS = listOf(null, "publication_date:desc", "cited_by_count:desc") }
    }

    private class TypeFilter : Filter.Select<String>("Type", arrayOf("Any", "Article", "Review", "Preprint", "Book", "Book chapter", "Thesis")) {
        companion object { val KEYS = listOf(null, "article", "review", "preprint", "book", "book-chapter", "dissertation") }
    }

    private class YearFilter : Filter.Text("Year (2020 or 2015-2020)")
}

/** Titles and abstracts can carry markup such as <i> and <sup>. */
internal object Html {
    private val tag = Regex("<[^>]+>")
    fun strip(s: String) = s.replace(tag, "").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace(Regex("\\s+"), " ").trim()
}
