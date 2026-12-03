package app.tachinovels.extension.all.openstax

import app.tachinovels.source.model.ChapterContent
import app.tachinovels.source.model.FilterList
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class OpenStaxTest {
    @Test fun titlesLoseTheirMarkup() {
        assertEquals("1.2 Basic Classes of Functions", OpenStax.title("""<span class="os-number">1.2</span><span class="os-divider"> </span><span class="os-text">Basic Classes of Functions</span>"""))
        assertEquals("Unit 1 Linear Equations", OpenStax.title("""<span class="os-number"><span class="os-part-text">Unit </span>1</span><span class="os-text">Linear Equations</span>"""))
        assertEquals("Preface", OpenStax.title("Preface"))
    }

    @Test fun pagesWithoutANumberTakeTheirChaptersTitle() {
        val toc = JSONObject(
            """{"revised":"2024-05-01T00:00:00+00:00","tree":{"id":"book@1","title":"Calculus","contents":[
              {"id":"p0@","title":"Preface"},
              {"id":"c1@1","title":"<span class=\"os-number\">1</span><span class=\"os-text\">Functions</span>","contents":[
                {"id":"p1@","title":"<span class=\"os-text\">Introduction</span>"},
                {"id":"p2@","title":"<span class=\"os-number\">1.1</span><span class=\"os-text\">Review</span>"}]}]}}""",
        )
        val ch = OpenStax.chapters(toc, "https://a/contents/book@1")
        assertEquals(listOf("Preface", "1 Functions: Introduction", "1.1 Review"), ch.map { it.name })
        assertEquals("https://a/contents/book@1:p2.json", ch[2].url)
        assertEquals(listOf(1f, 2f, 3f), ch.map { it.chapterNumber })
        assertTrue(ch.all { it.dateUpload > 0 })
    }

    @Test fun onlyLiveBooksTheReaderHas() {
        val items = JSONArray(
            """[{"cnx_id":"a","book_state":"live","meta":{"slug":"a"}},{"cnx_id":"b","book_state":"retired","meta":{"slug":"b"}},
               {"cnx_id":"c","book_state":"live","meta":{"slug":"c"}},{"cnx_id":"d","book_state":"live","meta":{"slug":"d"}}]""",
        )
        val rel = JSONObject("""{"a":{"defaultVersion":"1"},"b":{"defaultVersion":"1"},"d":{"defaultVersion":"1","retired":true}}""")
        assertEquals(listOf("a"), OpenStax.readable(items, rel).map { it.getString("cnx_id") })
    }

    @Test fun pageBodyWithAbsoluteFigures() {
        val html = OpenStax.pageHtml(
            """<html><head><style>x{}</style><script>y()</script></head><body><h1>Title</h1><img src="../resources/abc"/></body></html>""",
            "https://openstax.org/apps/archive/1/contents/book@1:p.json",
        )
        assertTrue(html, html.contains("https://openstax.org/apps/archive/1/resources/abc"))
        assertFalse(html.contains("script"))
    }

    @Test fun live() = runBlocking {
        assumeTrue(System.getenv("LIVE_TESTS") == "1")
        val s = OpenStax()
        val all = s.getPopularWorks(1).works
        println("${all.size} books")
        assertTrue(all.size > 50)
        val calc = s.getSearchWorks(1, "calculus volume 1", FilterList()).works.first()
        println("${calc.title} | ${calc.author} | ${calc.genre} | ${calc.thumbnailUrl}\n${calc.description}")
        val ch = s.getChapterList(calc)
        println(ch.take(8).joinToString("\n") { it.name })
        assertTrue(ch.size > 20)
        val html = (s.getChapterContent(ch[3]) as ChapterContent.Html).html
        println(html.take(1200))
        assertTrue(html.contains("<math") || html.contains("<p"))
    }
}
