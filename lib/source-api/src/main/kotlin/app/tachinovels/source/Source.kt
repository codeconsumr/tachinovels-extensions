package app.tachinovels.source

import app.tachinovels.source.model.ChapterContent
import app.tachinovels.source.model.FilterList
import app.tachinovels.source.model.SChapter
import app.tachinovels.source.model.SWork
import app.tachinovels.source.model.WorkKind
import app.tachinovels.source.model.WorksPage

/** Base contract every source implements. Mirrors Mihon's Source. */
interface Source {
    /** Stable id. Never change it once a source ships, or libraries lose their link. */
    val id: Long
    val name: String
    val lang: String get() = "en"

    /** What this source mostly serves. Used for icons and default reader mode. */
    val kind: WorkKind

    suspend fun getWorkDetails(work: SWork): SWork
    suspend fun getChapterList(work: SWork): List<SChapter>
    suspend fun getChapterContent(chapter: SChapter): ChapterContent
}

/** A source with a browsable catalogue. Mirrors Mihon's CatalogueSource. */
interface CatalogueSource : Source {
    val supportsLatest: Boolean

    suspend fun getPopularWorks(page: Int): WorksPage
    suspend fun getLatestUpdates(page: Int): WorksPage
    suspend fun getSearchWorks(page: Int, query: String, filters: FilterList): WorksPage
    fun getFilterList(): FilterList = FilterList()
}

/** Optional hook so the details screen can offer "Open in browser" like Mihon's WebView button. */
interface HasWebUrl {
    fun getWorkUrl(work: SWork): String
}

/** Entry point of a source extension. One extension may expose several sources. */
interface SourceFactory {
    fun createSources(): List<Source>
}
