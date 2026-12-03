package app.tachinovels.extension.en.europepmc

import app.tachinovels.source.model.ChapterContent
import app.tachinovels.source.model.Filter
import app.tachinovels.source.model.FilterList
import app.tachinovels.source.model.SChapter
import app.tachinovels.source.model.SWork
import app.tachinovels.source.model.WorkKind
import app.tachinovels.source.model.WorkStatus
import app.tachinovels.source.model.WorksPage
import app.tachinovels.source.online.HttpSource
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

/**
 * Europe PMC (https://europepmc.org): open-access life-science and biomedical papers through its
 * public REST API. Only papers whose full text Europe PMC holds are listed, and the reader gets
 * that full text (JATS XML) turned into HTML, so it reflows like a book.
 */
class EuropePmc : HttpSource() {
    override val name = "Europe PMC"
    override val baseUrl = "https://www.ebi.ac.uk/europepmc/webservices/rest"
    override val kind = WorkKind.PAPER
    override val supportsLatest = true

    /** The API pages with cursors; this remembers the cursor for each page number of each query. */
    private val cursors = ConcurrentHashMap<String, String>()

    override suspend fun getPopularWorks(page: Int) = search(page, "", "CITED desc")

    override suspend fun getLatestUpdates(page: Int) = search(page, "", "FIRST_PDATE_D desc")

    override suspend fun getSearchWorks(page: Int, query: String, filters: FilterList): WorksPage {
        var sort = ""
        filters.forEach { if (it is SortFilter) sort = SortFilter.KEYS[it.state] }
        return search(page, query.trim(), sort)
    }

    override fun getFilterList() = FilterList(SortFilter())

    override suspend fun getWorkDetails(work: SWork): SWork {
        val json = fetchString(searchUrl("PMCID:${pmcid(work)}", "", "*", 1))
        val r = JSONObject(json).getJSONObject("resultList").getJSONArray("result")
        return if (r.length() > 0) toWork(r.getJSONObject(0)) else work.copy(initialized = true)
    }

    override suspend fun getChapterList(work: SWork): List<SChapter> {
        val id = pmcid(work)
        val date = runCatching {
            // The light result type is enough for the date, and much smaller than "core".
            val r = JSONObject(fetchString(searchUrl("PMCID:$id", "", "*", 1, "lite"))).getJSONObject("resultList").getJSONArray("result")
            parseDate(r.getJSONObject(0).optString("firstPublicationDate"))
        }.getOrDefault(0L)
        return listOf(SChapter(url = "/$id/fullTextXML", name = "Full text", dateUpload = date, chapterNumber = 1f))
    }

    override suspend fun getChapterContent(chapter: SChapter): ChapterContent =
        ChapterContent.Html(JatsToHtml.convert(fetchString(baseUrl + chapter.url)), "https://europepmc.org/")

    override fun getWorkUrl(work: SWork) = "https://europepmc.org/article/PMC/${pmcid(work)}"

    private fun pmcid(work: SWork) = work.url.removePrefix("/")

    private fun searchUrl(query: String, sort: String, cursor: String, size: Int = PAGE_SIZE, type: String = "core") =
        "$baseUrl/search".toHttpUrl().newBuilder()
            .addQueryParameter("query", query)
            .addQueryParameter("format", "json")
            .addQueryParameter("resultType", type)
            .addQueryParameter("pageSize", size.toString())
            .addQueryParameter("cursorMark", cursor)
            .apply { if (sort.isNotEmpty()) addQueryParameter("sort", sort) }
            .build().toString()

    private suspend fun search(page: Int, query: String, sort: String): WorksPage {
        // Open access, with full text in Europe PMC: everything listed can be read in the app.
        val q = listOfNotNull(query.ifEmpty { null }?.let { "($it)" }, "OPEN_ACCESS:y", "IN_EPMC:y", "SRC:MED OR SRC:PMC")
            .joinToString(" AND ")
        val key = "$q|$sort"
        val cursor = if (page == 1) "*" else cursors["$key|$page"] ?: return WorksPage(emptyList(), false)
        val json = JSONObject(fetchString(searchUrl(q, sort, cursor)))
        val results = json.getJSONObject("resultList").getJSONArray("result")
        val next = json.optString("nextCursorMark")
        if (next.isNotEmpty() && next != cursor) cursors["$key|${page + 1}"] = next
        val works = (0 until results.length()).map { results.getJSONObject(it) }.filter { it.has("pmcid") }.map(::toWork)
        return WorksPage(works, results.length() == PAGE_SIZE && next.isNotEmpty() && next != cursor)
    }

    internal fun toWork(o: JSONObject): SWork {
        val title = clean(o.optString("title")).removeSuffix(".")
        val year = o.optString("pubYear")
        val doi = o.optString("doi").ifEmpty { null }
        val journal = o.optJSONObject("journalInfo")?.optJSONObject("journal")?.optString("title")?.ifEmpty { null }
        val authors = o.optJSONObject("authorList")?.optJSONArray("author")?.let { arr ->
            (0 until arr.length()).map { arr.getJSONObject(it) }.mapNotNull { a ->
                a.optString("fullName").ifEmpty { null } ?: a.optString("collectiveName").ifEmpty { null }
            }
        }.orEmpty()
        val keywords = o.optJSONObject("keywordList")?.optJSONArray("keyword")?.let { k -> (0 until k.length()).map { k.getString(it) } }.orEmpty()
        val abstract = clean(o.optString("abstractText"))
        val license = o.optString("license").ifEmpty { null }
        return SWork(
            url = "/" + o.getString("pmcid"),
            title = title,
            author = authors.joinToString(", ").ifEmpty { o.optString("authorString").ifEmpty { null } },
            description = listOfNotNull(
                abstract.ifEmpty { null },
                listOfNotNull(journal, year.ifEmpty { null }).joinToString(", ").ifEmpty { null },
                license?.let { "Licence: ${it.uppercase()}" },
            ).joinToString("\n\n"),
            genre = keywords.joinToString(", ").ifEmpty { null },
            status = WorkStatus.COMPLETED,
            kind = WorkKind.PAPER,
            doi = doi,
            citation = bibtex(o.getString("pmcid"), title, authors, year, doi, journal),
            initialized = true,
        )
    }

    private fun bibtex(pmcid: String, title: String, authors: List<String>, year: String, doi: String?, journal: String?): String {
        val key = (authors.firstOrNull()?.substringBefore(' ')?.lowercase()?.filter(Char::isLetter) ?: "pmc") + year
        return buildString {
            appendLine("@article{$key,")
            appendLine("  title = {$title},")
            if (authors.isNotEmpty()) appendLine("  author = {${authors.joinToString(" and ")}},")
            journal?.let { appendLine("  journal = {$it},") }
            if (year.isNotEmpty()) appendLine("  year = {$year},")
            doi?.let { appendLine("  doi = {$it},") }
            appendLine("  pmcid = {$pmcid},")
            appendLine("  url = {https://europepmc.org/article/PMC/$pmcid}")
            append("}")
        }
    }

    private class SortFilter : Filter.Select<String>("Sort", arrayOf("Relevance", "Newest", "Most cited")) {
        companion object { val KEYS = listOf("", "FIRST_PDATE_D desc", "CITED desc") }
    }

    companion object {
        const val PAGE_SIZE = 25

        /** Abstracts come with HTML tags (<i>, <sup>) in them. */
        fun clean(s: String) = Jsoup.parse(s).text().trim()

        fun parseDate(s: String): Long = runCatching {
            SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(s)!!.time
        }.getOrDefault(0L)
    }
}

/** Turns a JATS article (the XML journals and PMC use) into simple HTML for the app's reader. */
object JatsToHtml {
    fun convert(xml: String): String {
        val doc = Jsoup.parse(xml, "", Parser.xmlParser())
        val out = StringBuilder("<html><body>")
        val meta = doc.selectFirst("article-meta")
        meta?.selectFirst("title-group > article-title")?.let { out.append("<h1>").append(inline(it)).append("</h1>") }
        meta?.select("contrib-group > contrib[contrib-type=author]")?.mapNotNull { c ->
            c.selectFirst("name")?.let { n -> listOfNotNull(n.selectFirst("given-names")?.text(), n.selectFirst("surname")?.text()).joinToString(" ") }
                ?: c.selectFirst("collab")?.text()
        }?.takeIf { it.isNotEmpty() }?.let { out.append("<p><i>").append(esc(it.joinToString(", "))).append("</i></p>") }
        meta?.select("abstract")?.filter { it.attr("abstract-type").isEmpty() }?.forEach { abs ->
            out.append("<h2>Abstract</h2>")
            block(abs, out, 2)
        }
        doc.selectFirst("article > body")?.let { block(it, out, 1) }
        doc.selectFirst("article > back")?.let { back ->
            back.select("ack").forEach { out.append("<h2>Acknowledgements</h2>"); block(it, out, 2) }
            back.selectFirst("ref-list")?.let { refs ->
                out.append("<h2>References</h2><ol>")
                refs.select("ref").forEach { r ->
                    val cit = r.selectFirst("mixed-citation, element-citation, citation")
                    if (cit != null) out.append("<li>").append(citation(cit)).append("</li>")
                }
                out.append("</ol>")
            }
        }
        return out.append("</body></html>").toString()
    }

    private fun block(el: Element, out: StringBuilder, depth: Int) {
        el.children().forEach { c ->
            when (c.normalName()) {
                "sec", "app", "boxed-text" -> {
                    c.selectFirst("> title")?.let { t ->
                        val h = (depth + 1).coerceAtMost(6)
                        out.append("<h$h>").append(inline(t)).append("</h$h>")
                    }
                    block(c, out, depth + 1)
                }
                "title", "label" -> {}
                "p" -> out.append("<p>").append(inline(c)).append("</p>")
                "list" -> {
                    val tag = if (c.attr("list-type") in setOf("order", "alpha-lower", "alpha-upper", "roman-lower", "roman-upper")) "ol" else "ul"
                    out.append("<$tag>")
                    c.select("> list-item").forEach { li -> out.append("<li>"); li.select("> p").forEach { out.append(inline(it)).append(" ") }; out.append("</li>") }
                    out.append("</$tag>")
                }
                "disp-quote" -> { out.append("<blockquote>"); block(c, out, depth); out.append("</blockquote>") }
                "fig", "table-wrap" -> {
                    val label = c.selectFirst("> label")?.text()?.trim()
                    val caption = c.selectFirst("> caption")?.let { cap -> cap.select("title, p").joinToString(" ") { inline(it) } }
                    if (label != null || caption != null) {
                        out.append("<blockquote><p>")
                        label?.let { out.append("<b>").append(esc(it)).append("</b> ") }
                        caption?.let { out.append(it) }
                        out.append("</p></blockquote>")
                    }
                    // Tables come as XHTML: keep their text, one row to a line.
                    c.select("table tr").forEach { tr -> out.append("<p>").append(tr.children().joinToString(" | ") { inline(it) }).append("</p>") }
                }
                "disp-formula" -> out.append("<p><i>").append(esc(c.text())).append("</i></p>")
                "def-list" -> c.select("def-item").forEach { d ->
                    out.append("<p><b>").append(esc(d.selectFirst("term")?.text().orEmpty())).append("</b> ")
                        .append(d.selectFirst("def")?.let { inline(it) }.orEmpty()).append("</p>")
                }
                else -> if (c.children().isNotEmpty()) block(c, out, depth) else if (c.text().isNotBlank()) out.append("<p>").append(inline(c)).append("</p>")
            }
        }
    }

    /** Inline markup: italics, bold, super/subscript; everything else keeps only its text. */
    private fun inline(el: Element): String {
        val sb = StringBuilder()
        fun walk(n: Node) {
            when (n) {
                is TextNode -> sb.append(esc(n.text()))
                is Element -> {
                    val tag = when (n.normalName()) {
                        "italic", "i", "em" -> "i"; "bold", "b", "strong" -> "b"
                        "sup" -> "sup"; "sub" -> "sub"; "monospace" -> "code"
                        else -> null
                    }
                    if (n.normalName() in setOf("fig", "table-wrap", "disp-formula", "list")) return
                    if (tag != null) sb.append("<$tag>")
                    n.childNodes().forEach(::walk)
                    if (tag != null) sb.append("</$tag>")
                }
            }
        }
        el.childNodes().forEach(::walk)
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    private fun citation(c: Element): String =
        if (c.normalName() == "mixed-citation") inline(c)
        else listOfNotNull(
            c.select("person-group name").joinToString(", ") { n -> "${n.selectFirst("surname")?.text().orEmpty()} ${n.selectFirst("given-names")?.text().orEmpty()}".trim() }.ifEmpty { null },
            c.selectFirst("article-title")?.let { inline(it) },
            c.selectFirst("source")?.let { "<i>${inline(it)}</i>" },
            c.selectFirst("year")?.text(),
        ).joinToString(". ")

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
