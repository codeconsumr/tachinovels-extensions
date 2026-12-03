package app.tachinovels.extension.en.europepmc

import app.tachinovels.source.model.ChapterContent
import app.tachinovels.source.model.FilterList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class EuropePmcTest {
    @Test fun jatsBecomesHtml() {
        val xml = """<article><front><article-meta><title-group><article-title>On <italic>cells</italic></article-title></title-group>
            <contrib-group><contrib contrib-type="author"><name><surname>Doe</surname><given-names>Jane</given-names></name></contrib></contrib-group>
            <abstract><p>Short &amp; sweet.</p></abstract></article-meta></front>
            <body><sec><title>Intro</title><p>H<sub>2</sub>O and <xref ref-type="bibr">1</xref>.</p>
            <fig><label>Figure 1</label><caption><p>A cell.</p></caption><graphic/></fig>
            <sec><title>Detail</title><p>Deeper.</p></sec></sec></body>
            <back><ref-list><ref><mixed-citation>Smith J. A paper. 2020.</mixed-citation></ref></ref-list></back></article>"""
        val html = JatsToHtml.convert(xml)
        assertTrue(html, "<h1>On <i>cells</i></h1>" in html)
        assertTrue(html, "<p><i>Jane Doe</i></p>" in html)
        assertTrue(html, "<h2>Abstract</h2><p>Short &amp; sweet.</p>" in html)
        assertTrue(html, "<h2>Intro</h2><p>H<sub>2</sub>O and 1.</p>" in html)
        assertTrue(html, "<b>Figure 1</b> A cell." in html)
        assertTrue(html, "<h3>Detail</h3><p>Deeper.</p>" in html)
        assertTrue(html, "<li>Smith J. A paper. 2020.</li>" in html)
    }

    @Test fun live() = runBlocking {
        assumeTrue(System.getenv("LIVE_TESTS") == "1")
        val s = EuropePmc()
        val page = s.getSearchWorks(1, "crispr", FilterList())
        assertTrue(page.works.isNotEmpty())
        assertTrue(page.hasNextPage)
        val page2 = s.getSearchWorks(2, "crispr", FilterList())
        assertTrue(page2.works.none { w -> page.works.any { it.url == w.url } })
        val work = s.getWorkDetails(page.works.first())
        assertEquals(page.works.first().url, work.url)
        println("${work.title} | ${work.author} | ${work.doi}\n${work.citation}")
        val ch = s.getChapterList(work)
        assertEquals(1, ch.size)
        val html = (s.getChapterContent(ch.first()) as ChapterContent.Html).html
        println(html.take(1500))
        assertTrue(html.contains("<h2>"))
        assertTrue(s.getLatestUpdates(1).works.isNotEmpty())
    }
}
