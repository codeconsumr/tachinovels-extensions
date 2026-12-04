package app.tachinovels.extension.all.opentextbooks

import app.tachinovels.source.model.ChapterContent
import app.tachinovels.source.model.DocumentFormat
import app.tachinovels.source.model.FilterList
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class OpenTextbooksTest {
    private val book = JSONObject(
        """{"id":12,"title":"Money and Banking","edition_statement":null,"copyright_year":2012,"license":"Attribution-NonCommercial-ShareAlike",
           "description":"<p>An <b>introduction</b>.</p>","rating":4.5,"updated_at":"2026-05-18T10:00:00.000-05:00",
           "contributors":[{"contribution":"Author","first_name":"Robert","middle_name":"E.","last_name":"Wright"}],
           "publishers":[{"name":"Saylor Foundation"}],
           "subjects":[{"id":18,"name":"Accounting","parent_subject_id":2}],
           "formats":[
             {"type":"Online","url":"https://biz.libretexts.org/Bookshelves/Money"},
             {"type":"PDF","url":"https://www.saylor.org/site/textbooks/Money%20and%20Banking.pdf"},
             {"type":"PDF","url":"https://www.saylor.org/site/textbooks/Money%20and%20Banking.pdf"},
             {"type":"eBook","url":"https://resources.saylor.org/b/MoneyBanking.epub"}]}""",
    )

    @Test fun onlyDownloadableFilesBecomeChaptersEpubFirst() {
        val ch = OpenTextbooks.chapters(book)
        assertEquals(listOf("Book (EPUB) · resources.saylor.org", "Book (PDF) · resources.saylor.org"), ch.map { it.name })
        assertEquals("https://resources.saylor.org/wwwresources/archived/site/textbooks/Money%20and%20Banking.pdf", ch[1].url)
        assertEquals(listOf(1f, 2f), ch.map { it.chapterNumber })
        assertTrue(ch.all { it.dateUpload > 0 })
    }

    @Test fun oldSaylorLinksGoToTheArchive() {
        assertEquals("https://resources.saylor.org/wwwresources/archived/site/wp-content/uploads/2012/02/a.pdf",
            OpenTextbooks.fixUrl("https://www.saylor.org/site/wp-content/uploads/2012/02/a.pdf"))
        assertEquals("https://math.dartmouth.edu/~prob/prob/prob.pdf", OpenTextbooks.fixUrl("https://math.dartmouth.edu/~prob/prob/prob.pdf"))
    }

    @Test fun workCarriesAuthorLicenceAndSubjects() {
        val w = OpenTextbooks.toWork(book)
        assertEquals("/opentextbooks/textbooks/12", w.url)
        assertEquals("Robert E. Wright", w.author)
        assertEquals("Accounting", w.genre)
        assertTrue(w.description!!.startsWith("An introduction."))
        assertTrue(w.description!!.contains("Published 2012 by Saylor Foundation"))
        assertTrue(w.description!!.contains("Licence: Creative Commons Attribution-NonCommercial-ShareAlike"))
        assertTrue(OpenTextbooks.inSubject(book, 2))
        assertTrue(!OpenTextbooks.inSubject(book, 7))
    }

    @Test fun liveSearchAndRead() = runBlocking {
        assumeTrue(System.getenv("LIVE_TESTS") == "1")
        val src = OpenTextbooks()
        val page = src.getSearchWorks(1, "linear algebra", FilterList())
        assertTrue(page.works.isNotEmpty())
        val w = src.getWorkDetails(page.works.first())
        val chapters = src.getChapterList(w)
        assertTrue(chapters.isNotEmpty())
        val c = src.getChapterContent(chapters.first()) as ChapterContent.Document
        assertTrue(c.format == DocumentFormat.EPUB || c.format == DocumentFormat.PDF)
        assertTrue(src.getPopularWorks(1).works.isNotEmpty())
    }
}
