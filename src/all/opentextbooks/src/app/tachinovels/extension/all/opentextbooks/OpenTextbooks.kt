package app.tachinovels.extension.all.opentextbooks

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
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URI
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * The Open Textbook Library (https://open.umn.edu/opentextbooks), run by the University of
 * Minnesota: about 2,000 complete textbooks under open licences, most reviewed by faculty. Only
 * books with a downloadable PDF or EPUB are listed; each such file is a chapter.
 */
class OpenTextbooks : HttpSource() {
    override val name = "Open Textbook Library"
    override val lang = "all"
    override val baseUrl = "https://open.umn.edu"
    override val kind = WorkKind.BOOK
    // The library has no "newest" ordering.
    override val supportsLatest = false

    private val api = "$baseUrl/opentextbooks"

    override suspend fun getPopularWorks(page: Int) = list("$api/textbooks.json?page=$page", null)

    override suspend fun getLatestUpdates(page: Int) = getPopularWorks(page)

    override suspend fun getSearchWorks(page: Int, query: String, filters: FilterList): WorksPage {
        var subject: Int? = null
        filters.forEach { if (it is SubjectFilter && it.state > 0) subject = SubjectFilter.IDS[it.state] }
        val q = query.trim()
        return when {
            q.isNotEmpty() -> list("$api/textbooks.json?q=${URLEncoder.encode(q, "UTF-8")}&page=$page", subject)
            subject != null -> list("$api/subjects/$subject.json?page=$page", null)
            else -> getPopularWorks(page)
        }
    }

    override fun getFilterList() = FilterList(SubjectFilter())

    private suspend fun list(url: String, subject: Int?): WorksPage {
        val json = JSONObject(fetchString(url))
        val books = json.optJSONArray("data").objects()
            .filter { files(it).isNotEmpty() && (subject == null || inSubject(it, subject)) }
        return WorksPage(books.map(::toWork), json.optJSONObject("links")?.optString("next").orEmpty().isNotEmpty())
    }

    override suspend fun getWorkDetails(work: SWork): SWork = toWork(book(work))

    override suspend fun getChapterList(work: SWork): List<SChapter> {
        val b = book(work)
        val chapters = chapters(b)
        if (chapters.isEmpty()) throw Exception("This textbook has no PDF or EPUB to download any more. Its web page may still have it.")
        return chapters
    }

    private suspend fun book(work: SWork): JSONObject =
        JSONObject(fetchString(baseUrl + work.url + ".json")).let { it.optJSONObject("data") ?: it }

    override suspend fun getChapterContent(chapter: SChapter): ChapterContent =
        ChapterContent.Document(chapter.url, if (isEpub(chapter.url)) DocumentFormat.EPUB else DocumentFormat.PDF)

    override fun getWorkUrl(work: SWork) = baseUrl + work.url

    private class SubjectFilter : Filter.Select<String>("Subject", NAMES) {
        companion object {
            val NAMES = arrayOf(
                "Any", "Business", "Computer Science", "Education", "Engineering & Technology", "Humanities",
                "Journalism, Media & Communications", "Law", "Mathematics", "Medicine", "Natural Sciences", "Social Sciences", "Student Success",
            )
            val IDS = arrayOf(0, 2, 3, 5, 13, 6, 16, 11, 7, 17, 8, 9, 10)
        }
    }

    companion object {
        private val FILE = Regex("""\.(pdf|epub)(\?.*)?$""", RegexOption.IGNORE_CASE)

        private fun isEpub(url: String) = url.substringBefore('?').endsWith(".epub", true)

        /** The book's formats that are a file to download, not a web page; one per address. */
        internal fun files(b: JSONObject): List<JSONObject> =
            b.optJSONArray("formats").objects()
                .filter { FILE.containsMatchIn(it.optString("url")) }
                .map { JSONObject(it.toString()).put("url", fixUrl(it.getString("url"))) }
                .distinctBy { it.optString("url") }

        /**
         * Saylor moved its old textbooks to an archive: the library still links the old site, which
         * now answers with a web page. The same path under the archive is the file.
         */
        internal fun fixUrl(url: String): String =
            SAYLOR_OLD.find(url)?.let { "https://resources.saylor.org/wwwresources/archived/site/" + url.substring(it.range.last + 1) } ?: url

        private val SAYLOR_OLD = Regex("""^https?://(www\.)?saylor\.org/site/""")

        internal fun inSubject(b: JSONObject, id: Int) =
            b.optJSONArray("subjects").objects().any { it.optInt("id") == id || it.optInt("parent_subject_id") == id }

        private fun authors(b: JSONObject): List<String> = b.optJSONArray("contributors").objects()
            .filter { it.optString("contribution").equals("Author", true) || it.optString("contribution").isEmpty() }
            .mapNotNull { c ->
                listOf("first_name", "middle_name", "last_name").map { c.optString(it).takeUnless { v -> v == "null" }.orEmpty() }
                    .filter { it.isNotBlank() }.joinToString(" ").ifEmpty { null }
            }

        internal fun toWork(b: JSONObject): SWork {
            val publishers = b.optJSONArray("publishers").objects().mapNotNull { it.optString("name").ifEmpty { null } }.distinct()
            val year = b.optInt("copyright_year").takeIf { it > 0 }
            return SWork(
                url = "/opentextbooks/textbooks/" + b.getInt("id"),
                title = listOfNotNull(b.getString("title").trim(), b.optString("edition_statement").takeUnless { it.isBlank() || it == "null" }).joinToString(", "),
                author = authors(b).joinToString(", ").ifEmpty { publishers.firstOrNull() },
                description = listOfNotNull(
                    Jsoup.parse(b.optString("description")).text().ifEmpty { null },
                    listOfNotNull(year?.let { "Published $it" }, publishers.joinToString(", ").ifEmpty { null }?.let { "by $it" })
                        .joinToString(" ").ifEmpty { null },
                    b.optString("license").ifEmpty { null }?.let { "Licence: " + if (it.startsWith("Attribution")) "Creative Commons $it" else it },
                    b.optDouble("rating").takeIf { !it.isNaN() && it > 0 }?.let { "Faculty rating: $it out of 5" },
                ).joinToString("\n\n").ifEmpty { null },
                genre = b.optJSONArray("subjects").objects().mapNotNull { it.optString("name").ifEmpty { null } }.joinToString(", ").ifEmpty { null },
                status = WorkStatus.COMPLETED,
                kind = WorkKind.BOOK,
                initialized = true,
            )
        }

        /** Each file is a chapter, named by its type and the site it comes from ("EPUB · saylor.org"). */
        internal fun chapters(b: JSONObject): List<SChapter> {
            val date = runCatching {
                SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(b.optString("updated_at").take(10))!!.time
            }.getOrDefault(0L)
            return files(b).sortedBy { if (isEpub(it.getString("url"))) 0 else 1 }.mapIndexed { i, f ->
                val url = f.getString("url")
                val host = runCatching { URI(url).host.removePrefix("www.") }.getOrNull()
                SChapter(
                    url = url,
                    name = listOfNotNull(if (isEpub(url)) "Book (EPUB)" else "Book (PDF)", host).joinToString(" · "),
                    dateUpload = date,
                    chapterNumber = (i + 1).toFloat(),
                )
            }
        }

        private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
    }
}
