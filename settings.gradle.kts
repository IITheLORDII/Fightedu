pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Google'ın resmi Maven Central aynası: Maven Central büyük dosyalarda (ör. Robolectric çalışma
        // zamanı) sık sık 429 "Too Many Requests" döndürüyor; içerik aynı, bulunamayan Central'dan alınır
        maven("https://maven-central.storage-download.googleapis.com/maven2/") {
            name = "MavenCentralGoogleMirror"
        }
        mavenCentral()
    }
}

rootProject.name = "FightEdu"
include(":app")
include(":core")
