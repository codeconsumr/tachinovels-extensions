package app.tachinovels.extension.all.openstax

import app.tachinovels.source.model.ChapterContent
import app.tachinovels.source.model.Filter
import app.tachinovels.source.model.FilterList
import app.tachinovels.source.model.SChapter
import app.tachinovels.source.model.SWork
import app.tachinovels.source.model.WorkKind
import app.tachinovels.source.model.WorkStatus
import app.tachinovels.source.model.WorksPage
import app.tachinovels.source.online.HttpSource
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * OpenStax (https://openstax.org): free, peer-reviewed textbooks from Rice University, openly
 * licensed (CC BY and similar). Each section of a book is a chapter, read from the same archive
 * the OpenStax web reader uses, so it reflows, with its figures and maths.
 */
class OpenStax : HttpSource() {
    override val name = "OpenStax"
    override val lang = "all"
    override val baseUrl = "https://openstax.org"
    override val kind = WorkKind.BOOK
    override val supportsLatest = true

    private val lock = Mutex()
    @Volatile private var catalogue: List<JSONObject>? = null
    @Volatile private var release: JSONObject? = null

    /** The whole catalogue is about 130 books: one request, kept for the session. */
    private suspend fun books(): List<JSONObject> = lock.withLock {
        catalogue ?: run {
            val cms = JSONObject(fetchString("$baseUrl/apps/cms/api/v2/pages/?type=books.Book&limit=500&fields=$FIELDS"))
            val rel = releaseInfo()
            readable(cms.getJSONArray("items"), rel.getJSONObject("books")).also { catalogue = it }
        }
    }

    private suspend fun releaseInfo(): JSONObject = release ?: JSONObject(fetchString("$baseUrl/rex/release.json")).also { release = it }

    // OpenStax keeps no popularity figures: its own order, which puts the newest titles first.
    override suspend fun getPopularWorks(page: Int) = WorksPage(books().map(::toWork), false)

    override suspend fun getLatestUpdates(page: Int) =
        WorksPage(books().sortedByDescending { it.optString("publish_date") }.map(::toWork), false)

    override suspend fun getSearchWorks(page: Int, query: String, filters: FilterList): WorksPage {
        var subject: String? = null
        filters.forEach { if (it is SubjectFilter && it.state > 0) subject = SubjectFilter.SUBJECTS[it.state] }
        val q = query.trim()
        val found = books().filter { b ->
            (subject == null || subjects(b).any { it.equals(subject, true) || SubjectFilter.SPANISH[it] == subject }) &&
                (q.isEmpty() || b.optString("title").contains(q, true) || subjects(b).any { it.contains(q, true) } ||
                    authors(b).any { it.contains(q, true) })
        }
        return WorksPage(found.map(::toWork), false)
    }

    override fun getFilterList() = FilterList(SubjectFilter())

    override suspend fun getWorkDetails(work: SWork): SWork =
        books().firstOrNull { slug(it) == slug(work) }?.let(::toWork) ?: work.copy(initialized = true)

    override suspend fun getChapterList(work: SWork): List<SChapter> {
        val book = books().firstOrNull { slug(it) == slug(work) } ?: throw Exception("This book is no longer on OpenStax")
        val rel = releaseInfo()
        val uuid = book.getString("cnx_id")
        val version = rel.getJSONObject("books").getJSONObject(uuid).getString("defaultVersion")
        val archive = baseUrl + rel.getString("archiveUrl")
        val toc = JSONObject(fetchString("$archive/contents/$uuid@$version.json"))
        return chapters(toc, "$archive/contents/$uuid@$version")
    }

    override suspend fun getChapterContent(chapter: SChapter): ChapterContent {
        val page = JSONObject(fetchString(chapter.url))
        return ChapterContent.Html(pageHtml(page.getString("content"), chapter.url), chapter.url)
    }

    override fun getWorkUrl(work: SWork) = "$baseUrl/details/books/${slug(work)}"

    private fun slug(work: SWork) = work.url.removePrefix("/")

    private class SubjectFilter : Filter.Select<String>("Subject", SUBJECTS) {
        companion object {
            val SUBJECTS = arrayOf("Any", "Math", "Science", "Social Sciences", "Humanities", "Business", "Computer Science", "Nursing", "College Success")
            /** The Spanish editions use Spanish subject names. */
            val SPANISH = mapOf("Matemáticas" to "Math", "Ciencia" to "Science", "Empresarial" to "Business")
        }
    }

    companion object {
        private const val FIELDS = "title,cover_url,book_state,cnx_id,description,authors,book_subjects,publish_date,license_name,license_version"

        /** Live books the web reader can open: not retired, and present in its release list. */
        internal fun readable(items: JSONArray, releaseBooks: JSONObject): List<JSONObject> =
            (0 until items.length()).map { items.getJSONObject(it) }.filter { b ->
                val state = b.optString("book_state")
                val rel = releaseBooks.optJSONObject(b.optString("cnx_id"))
                (state == "live" || state == "new_edition_available") && rel != null && !rel.optBoolean("retired")
            }

        private fun slug(b: JSONObject) = b.getJSONObject("meta").getString("slug")

        private fun subjects(b: JSONObject) = b.optJSONArray("book_subjects").objects().mapNotNull { it.optString("subject_name").ifEmpty { null } }.distinct()

        private fun authors(b: JSONObject) = b.optJSONArray("authors").objects()
            .filter { it.optJSONObject("value")?.optBoolean("senior_author") == true }
            .mapNotNull { it.optJSONObject("value")?.optString("name")?.ifEmpty { null } }

        internal fun toWork(b: JSONObject): SWork {
            val license = b.optString("license_name").ifEmpty { null }?.let { n -> b.optString("license_version").ifEmpty { null }?.let { "$n $it" } ?: n }
            return SWork(
                url = "/" + slug(b),
                title = b.getString("title"),
                author = authors(b).joinToString(", ").ifEmpty { "OpenStax" },
                description = listOfNotNull(
                    Jsoup.parse(b.optString("description")).text().ifEmpty { null },
                    b.optString("publish_date").takeIf { it.length >= 4 }?.let { "Published ${it.take(4)} by OpenStax, Rice University" },
                    license?.let { "Licence: $it" },
                ).joinToString("\n\n").ifEmpty { null },
                genre = subjects(b).joinToString(", ").ifEmpty { null },
                status = WorkStatus.COMPLETED,
                thumbnailUrl = b.optString("cover_url").ifEmpty { null },
                kind = WorkKind.BOOK,
                initialized = true,
            )
        }

        /**
         * Every page of the table of contents, in reading order. A page without its own number
         * ("Introduction", "Key Terms") takes its chapter's title in front, so the list makes sense.
         */
        internal fun chapters(toc: JSONObject, pagePrefix: String): List<SChapter> {
            val date = runCatching {
                SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(toc.optString("revised").take(10))!!.time
            }.getOrDefault(0L)
            val out = mutableListOf<SChapter>()
            fun walk(node: JSONObject, parent: String?) {
                val kids = node.optJSONArray("contents")
                val title = title(node.optString("title"))
                if (kids == null) {
                    val numbered = node.optString("title").contains("os-number")
                    val name = if (numbered || parent == null) title else "$parent: $title"
                    val id = node.getString("id").substringBefore('@')
                    out += SChapter(url = "$pagePrefix:$id.json", name = name, dateUpload = date, chapterNumber = (out.size + 1).toFloat())
                } else {
                    // The book itself (the root) gives no prefix.
                    val prefix = if (node === toc.optJSONObject("tree")) null else title
                    kids.objects().forEach { walk(it, prefix) }
                }
            }
            toc.optJSONObject("tree")?.let { walk(it, null) }
            return out
        }

        /** Titles come as HTML: "<span class=os-number>1.2</span><span class=os-text>Functions</span>". */
        internal fun title(html: String): String {
            val doc = Jsoup.parseBodyFragment(html)
            val number = doc.select(".os-number").text().trim()
            val text = doc.select(".os-text").text().trim().ifEmpty { doc.text().removePrefix(number).trim() }
            return listOf(number, text).filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { doc.text().trim() }
        }

        /** The page's body only, with figures pointing at absolute addresses (the archive links them relatively). */
        internal fun pageHtml(content: String, pageUrl: String): String {
            val doc = Jsoup.parse(content, pageUrl)
            doc.select("script, style, head").remove()
            doc.select("img[src]").forEach { it.attr("src", it.absUrl("src")) }
            return doc.body().html()
        }

        private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
    }
}
