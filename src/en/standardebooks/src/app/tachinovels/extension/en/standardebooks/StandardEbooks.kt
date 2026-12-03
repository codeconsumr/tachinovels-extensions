package app.tachinovels.extension.en.standardebooks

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
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * Standard Ebooks (https://standardebooks.org): carefully proofread, public domain EPUBs with
 * proper typography and covers. Their public site is scraped (their OPDS feeds are for patrons).
 * Each book is one work with one EPUB "chapter"; the reader splits it into sections.
 */
class StandardEbooks : HttpSource() {
    override val name = "Standard Ebooks"
    override val baseUrl = "https://standardebooks.org"
    override val kind = WorkKind.BOOK
    override val supportsLatest = true

    override suspend fun getPopularWorks(page: Int) = browse(page) { addQueryParameter("sort", "popularity") }

    override suspend fun getLatestUpdates(page: Int) = browse(page) { addQueryParameter("sort", "newest") }

    override suspend fun getSearchWorks(page: Int, query: String, filters: FilterList) = browse(page) {
        if (query.isNotBlank()) addQueryParameter("query", query.trim())
        var sorted = false
        filters.forEach { f ->
            when (f) {
                is SubjectFilter -> f.key?.let { addQueryParameter("tags[]", it) }
                is SortFilter -> { addQueryParameter("sort", SortFilter.KEYS[f.state]); sorted = true }
                else -> {}
            }
        }
        if (!sorted) addQueryParameter("sort", if (query.isBlank()) "popularity" else "relevance")
    }

    override fun getFilterList() = FilterList(SubjectFilter(), SortFilter())

    override suspend fun getWorkDetails(work: SWork): SWork = parseDetails(Jsoup.parse(fetchString(baseUrl + work.url), baseUrl), work)

    /**
     * Reads the real EPUB link from the book's page. Books that aren't in the U.S. public domain
     * yet have a placeholder page with no downloads, so they get no chapters.
     */
    override suspend fun getChapterList(work: SWork): List<SChapter> {
        val doc = Jsoup.parse(fetchString(baseUrl + work.url), baseUrl)
        val url = downloadUrl(doc) ?: return emptyList()
        return listOf(SChapter(url = url, name = "Book (EPUB)", chapterNumber = 1f))
    }

    /**
     * The download link answers with a "Your download has started" page whose meta refresh holds the
     * real address, with a short-lived token: the same step a browser takes. Done here, just before
     * the download, so the token is fresh.
     */
    override suspend fun getChapterContent(chapter: SChapter): ChapterContent {
        val page = fetch(GET(chapter.url)).use { r ->
            if (r.header("Content-Type").orEmpty().contains("html")) r.body!!.string() else null
        }
        val url = page?.let { tokenUrl(Jsoup.parse(it, chapter.url)) } ?: chapter.url
        return ChapterContent.Document(url, DocumentFormat.EPUB)
    }

    private suspend fun browse(page: Int, block: okhttp3.HttpUrl.Builder.() -> Unit): WorksPage {
        val url = "$baseUrl/ebooks".toHttpUrl().newBuilder()
            .addQueryParameter("page", page.toString())
            .addQueryParameter("per-page", "48")
            .apply(block)
            .build()
        return parseList(Jsoup.parse(fetchString(url.toString()), baseUrl))
    }

    private class SubjectFilter : Filter.Select<String>("Subject", SUBJECTS.map { it.second }.toTypedArray()) {
        val key get() = SUBJECTS[state].first
    }

    private class SortFilter : Filter.Select<String>(
        "Sort", arrayOf("Relevance", "Newest release", "Author A to Z", "Easiest to read", "Shortest first", "Popularity"),
    ) {
        companion object { val KEYS = listOf("relevance", "newest", "author-alpha", "reading-ease", "length", "popularity") }
    }

    companion object {
        val SUBJECTS = listOf(
            null to "All", "adventure" to "Adventure", "autobiography" to "Autobiography", "biography" to "Biography",
            "childrens" to "Children’s", "comedy" to "Comedy", "drama" to "Drama", "fantasy" to "Fantasy",
            "fiction" to "Fiction", "horror" to "Horror", "memoir" to "Memoir", "mystery" to "Mystery",
            "nonfiction" to "Nonfiction", "philosophy" to "Philosophy", "poetry" to "Poetry", "satire" to "Satire",
            "science-fiction" to "Science Fiction", "shorts" to "Shorts", "spirituality" to "Spirituality", "travel" to "Travel",
        )

        /**
         * The compatible EPUB link on a book page (not the Kobo or "advanced" builds), or null for
         * a placeholder. "?source=download" makes the site serve the file instead of a thank-you page.
         */
        fun downloadUrl(doc: Document): String? {
            val links = doc.select("a[href*=/downloads/]").map { it.absUrl("href").substringBefore('?') }
                .filter { it.endsWith(".epub") && !it.endsWith(".kepub.epub") && !it.endsWith("_advanced.epub") }
            return links.firstOrNull()?.let { "$it?source=download" }
        }

        /** The file address in a download page's meta refresh ("0; url=/ebooks/…epub?download-token=…"). */
        fun tokenUrl(doc: Document): String? {
            val content = doc.selectFirst("meta[http-equiv~=(?i)refresh]")?.attr("content") ?: return null
            val target = Regex("""url\s*=\s*['"]?([^'"]+)""", RegexOption.IGNORE_CASE).find(content)?.groupValues?.get(1)?.trim() ?: return null
            return runCatching { java.net.URI(doc.location()).resolve(target).toString() }.getOrNull()
        }

        /** Placeholder pages say when the book enters the public domain. */
        fun placeholderNote(doc: Document): String? =
            doc.select("main p").map { it.text() }.firstOrNull { "public domain" in it && "will" in it }

        fun parseList(doc: Document): WorksPage {
            // "not-pd" items are placeholders for books still under U.S. copyright: nothing to read yet.
            val works = doc.select("ol.ebooks-list > li:not(.not-pd)").mapNotNull { li ->
                val path = li.attr("about").ifBlank { li.selectFirst("a[property=schema:url]")?.attr("href") } ?: return@mapNotNull null
                val title = li.selectFirst("[property=schema:name]")?.text() ?: return@mapNotNull null
                SWork(
                    url = path,
                    title = title,
                    author = li.select("p.author [property=schema:name]").eachText().joinToString(", ").ifBlank { null },
                    thumbnailUrl = li.selectFirst("img")?.absUrl("src")?.ifBlank { null },
                    status = WorkStatus.COMPLETED,
                    kind = WorkKind.BOOK,
                )
            }
            val next = doc.select("nav.pagination > a").firstOrNull { it.text().trim() == "Next" }
            val hasNext = next != null && next.attr("aria-disabled") != "true" && next.hasAttr("href")
            return WorksPage(works, hasNext)
        }

        fun parseDetails(doc: Document, work: SWork): SWork {
            val book = doc.selectFirst("[typeof=schema:Book]") ?: doc
            val description = book.selectFirst("[property=schema:description]")?.select("p")?.eachText()?.joinToString("\n\n")
                ?: book.selectFirst("[property=schema:abstract]")?.let { it.attr("content").ifBlank { it.text() } }?.ifBlank { null }
                ?: placeholderNote(doc)
            val tags = doc.select("ul.tags a").eachText()
            val cover = doc.selectFirst("meta[property=og:image]")?.attr("content")?.ifBlank { null }
            return work.copy(
                title = book.selectFirst("h1")?.text()?.ifBlank { null } ?: work.title,
                author = book.select("[property=schema:author] > [property=schema:name], [property=schema:author] [property=schema:name]")
                    .eachText().distinct().joinToString(", ").ifBlank { work.author },
                description = description ?: work.description,
                genre = tags.distinct().take(12).joinToString(", ").ifBlank { null },
                thumbnailUrl = cover ?: work.thumbnailUrl,
                status = WorkStatus.COMPLETED,
                kind = WorkKind.BOOK,
                initialized = true,
            )
        }
    }
}
