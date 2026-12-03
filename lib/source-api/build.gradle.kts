// A copy of the TachiNovels app's source-api module (tools/sync-source-api.sh refreshes it).
// Extensions compile against it but don't ship it: at runtime they use the app's own copy.
plugins { alias(libs.plugins.kotlin.jvm) }
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    api(libs.coroutines.core)
    api(libs.okhttp)
    api(libs.jsoup)
}
dependencies { api(libs.kotlin.stdlib) }
