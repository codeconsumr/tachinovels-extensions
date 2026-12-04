package app.tachinovels.source

/**
 * Mihon's ConfigurableSource: a source with its own settings, shown under the source's settings
 * button. Added in source API 1.1; an extension that uses it must say lib 1.1.
 */
interface ConfigurableSource : Source {
    /** The settings, in the order shown. Read their values from [preferences]. */
    fun preferenceItems(): List<SourcePreference>

    /** This source's own saved values, kept by the app per source id. */
    val preferences: SourcePreferences get() = SourcePreferences.forSource(id)
}

/** One setting on a source's settings screen. [key] is how its value is saved. */
sealed class SourcePreference(val key: String, val title: String, val summary: String?) {
    class Text(key: String, title: String, summary: String? = null, val default: String = "", val secret: Boolean = false) :
        SourcePreference(key, title, summary)

    class Switch(key: String, title: String, summary: String? = null, val default: Boolean = false) :
        SourcePreference(key, title, summary)

    /** [entries] pairs a saved value with the label shown for it. */
    class Select(key: String, title: String, summary: String? = null, val entries: List<Pair<String, String>>, val default: String) :
        SourcePreference(key, title, summary)
}

/** Saved values for one source. The app supplies the real store; tests get one kept in memory. */
interface SourcePreferences {
    fun getString(key: String, default: String): String
    fun getBoolean(key: String, default: Boolean): Boolean
    fun putString(key: String, value: String)
    fun putBoolean(key: String, value: Boolean)

    companion object {
        /** Swapped in by the app at startup. */
        @Volatile
        var factory: (Long) -> SourcePreferences = { InMemory() }
        private val memory = HashMap<Long, SourcePreferences>()

        fun forSource(id: Long): SourcePreferences = synchronized(memory) { memory.getOrPut(id) { factory(id) } }

        /** For the app, after it replaces [factory]: forget stores made before that. */
        fun reset() = synchronized(memory) { memory.clear() }
    }

    class InMemory : SourcePreferences {
        private val values = HashMap<String, Any>()
        override fun getString(key: String, default: String) = values[key] as? String ?: default
        override fun getBoolean(key: String, default: Boolean) = values[key] as? Boolean ?: default
        override fun putString(key: String, value: String) { values[key] = value }
        override fun putBoolean(key: String, value: Boolean) { values[key] = value }
    }
}
