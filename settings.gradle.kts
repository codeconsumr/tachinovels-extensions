pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "tachinovels-extensions"

include(":lib:source-api")

// Every folder under src/<lang>/<name> with a build.gradle is an extension.
file("src").listFiles()?.filter { it.isDirectory }?.forEach { lang ->
    lang.listFiles()?.filter { File(it, "build.gradle").exists() }?.forEach { ext ->
        include(":${lang.name}-${ext.name}")
        project(":${lang.name}-${ext.name}").projectDir = ext
    }
}
