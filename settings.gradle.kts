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

plugins { id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0" }

dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    google()
    mavenCentral()
  }
}

rootProject.name = "LOADERS"

// The yt-dlp launcher lives in its own private repository, so it is consumed as a composite
// build instead of a published artifact. Clone the two repositories side by side, or point
// ytdlpLauncherDir at the launcher checkout (-PytdlpLauncherDir=/absolute/path).
val ytdlpLauncherDir = providers.gradleProperty("ytdlpLauncherDir")
  .getOrElse("../ytdlp-launcher-android")

includeBuild(ytdlpLauncherDir) {
  dependencySubstitution {
    substitute(module("com.example:ytdlp-launcher")).using(project(":launcher"))
  }
}

include(":app")
