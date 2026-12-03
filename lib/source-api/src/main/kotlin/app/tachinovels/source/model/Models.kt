package app.tachinovels.source.model

/**
 * The text-world equivalent of Mihon's SManga. A "work" is anything that sits in the
 * library: a serial novel (many chapters), a book (one work, usually one file) or a
 * paper (one work, with versions as chapters).
 */
data class SWork(
    /** Path or URL that is unique within its source. */
    var url: String,
    var title: String,
    var author: String? = null,
    var description: String? = null,
    /** Comma-separated subjects or tags, like Mihon's genre field. */
    var genre: String? = null,
    var status: Int = WorkStatus.UNKNOWN,
    var thumbnailUrl: String? = null,
    var kind: WorkKind = WorkKind.BOOK,
    /** Paper metadata. Null for non-papers. */
    var doi: String? = null,
    var citation: String? = null,
    var initialized: Boolean = false,
)

enum class WorkKind { SERIAL, BOOK, PAPER }

object WorkStatus {
    const val UNKNOWN = 0
    const val ONGOING = 1
    const val COMPLETED = 2
    const val HIATUS = 3
    const val CANCELLED = 4
}

/** A readable unit of a work: a chapter of a serial, the file of a book, a version of a paper. */
data class SChapter(
    var url: String,
    var name: String,
    var dateUpload: Long = 0,
    /** -1 when the source does not number its chapters. */
    var chapterNumber: Float = -1f,
    /** Free-form label, like "v2" for a paper version or a translator credit. */
    var scanlator: String? = null,
)

data class WorksPage(val works: List<SWork>, val hasNextPage: Boolean)

/** What a source returns when asked for a chapter's content. */
sealed interface ChapterContent {
    /** Reflowable HTML, as served by web novel sites. */
    data class Html(val html: String, val baseUrl: String? = null) : ChapterContent

    /** A file the app must download and open: EPUB or PDF. */
    data class Document(val url: String, val format: DocumentFormat) : ChapterContent
}

enum class DocumentFormat(val extension: String, val mimeType: String) {
    EPUB("epub", "application/epub+zip"),
    PDF("pdf", "application/pdf"),
    HTML("html", "text/html"),
    ;

    companion object {
        fun fromExtension(ext: String) = entries.firstOrNull { it.extension.equals(ext, ignoreCase = true) }
    }
}
