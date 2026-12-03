package app.tachinovels.extension.all.openalex

import app.tachinovels.source.model.ChapterContent
import app.tachinovels.source.model.FilterList
import app.tachinovels.source.model.WorkKind
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class OpenAlexTest {
    private val work = JSONObject(
        """{"id":"https://openalex.org/W1","doi":"https://doi.org/10.1/x","display_name":"On <i>cells</i>",
        "publication_year":2021,"publication_date":"2021-07-15","type":"article","cited_by_count":42,
        "authorships":[{"author":{"display_name":"Jane Doe"}},{"author":{"display_name":"John Roe"}}],
        "primary_location":{"source":{"display_name":"Nature"}},
        "primary_topic":{"field":{"display_name":"Biology"},"subfield":{"display_name":"Cell Biology"}},
        "keywords":[{"display_name":"Mitosis"}],
        "abstract_inverted_index":{"Cells":[0],"divide":[1],"often.":[2]},
        "best_oa_location":{"is_oa":true,"pdf_url":"https://pub.example/x.pdf","version":"publishedVersion","license":"cc-by","source":{"display_name":"Nature"}},
        "locations":[
          {"is_oa":true,"pdf_url":"https://pub.example/x.pdf","version":"publishedVersion","source":{"display_name":"Nature"}},
          {"is_oa":true,"pdf_url":null,"version":"publishedVersion","source":{"display_name":"PubMed"}},
          {"is_oa":true,"pdf_url":"https://arxiv.org/pdf/1.pdf","version":"submittedVersion","source":{"display_name":"arXiv"}},
          {"is_oa":false,"pdf_url":"https://paywall.example/x.pdf","version":"publishedVersion"},
          {"is_oa":true,"pdf_url":"https://repo.example.org/a.pdf","version":"acceptedVersion","source":null}
        ]}""",
    )

    @Test fun readsAWork() {
        val w = OpenAlex.toWork(work)
        assertEquals("/W1", w.url)
        assertEquals("On cells", w.title)
        assertEquals("Jane Doe, John Roe", w.author)
        assertEquals("10.1/x", w.doi)
        assertEquals(WorkKind.PAPER, w.kind)
        assertEquals("Cells divide often.\n\nNature, 2021\n\nCited by 42\n\nLicence: CC BY", w.description)
        assertEquals("Biology, Cell Biology, Mitosis", w.genre)
        assertTrue(w.citation!!, w.citation!!.startsWith("@article{roe2021,") || w.citation!!.startsWith("@article{doe2021,"))
        assertTrue(w.initialized)
    }

    @Test fun oneFilePerOpenCopy() {
        val ch = OpenAlex.chapters(work)
        assertEquals(listOf("Published version · Nature", "Preprint · arXiv", "Accepted manuscript · repo.example.org"), ch.map { it.name })
        assertEquals(listOf(1f, 2f, 3f), ch.map { it.chapterNumber })
        assertTrue(ch.all { it.dateUpload > 0 })
    }

    @Test fun abstractsComeBackInOrder() {
        assertEquals("a b a", OpenAlex.abstract(JSONObject("""{"a":[0,2],"b":[1]}""")))
        assertNull(OpenAlex.abstract(JSONObject("{}")))
    }

    @Test fun live() = runBlocking {
        assumeTrue(System.getenv("LIVE_TESTS") == "1")
        val s = OpenAlex()
        val page = s.getSearchWorks(1, "protein folding", FilterList())
        assertTrue(page.works.isNotEmpty())
        assertTrue(page.hasNextPage)
        val page2 = s.getSearchWorks(2, "protein folding", FilterList())
        assertTrue(page2.works.none { w -> page.works.any { it.url == w.url } })
        val work = s.getWorkDetails(page.works.first())
        assertEquals(page.works.first().url, work.url)
        println("${work.title} | ${work.author} | ${work.doi}\n${work.description}\n${work.citation}")
        val ch = s.getChapterList(work)
        println(ch.joinToString("\n") { "${it.name} ${it.url}" })
        assertTrue(ch.isNotEmpty())
        assertTrue(s.getChapterContent(ch.first()) is ChapterContent.Document)
        assertTrue(s.getPopularWorks(1).works.isNotEmpty())
        assertTrue(s.getLatestUpdates(1).works.isNotEmpty())
    }
}
