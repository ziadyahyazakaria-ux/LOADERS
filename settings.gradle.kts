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


// The launcher library is public at https://github.com/ziadyahyazakaria-ux/ytdlp-android-kit.
// Consume it as a composite build. Clone the two repositories side by side, or point
// ytdlpLauncherDir at the library checkout (-PytdlpLauncherDir=/absolute/path).
val ytdlpLauncherDir = providers.gradleProperty("ytdlpLauncherDir")
  .getOrElse("../ytdlp-android-kit")


includeBuild(ytdlpLauncherDir) {
  dependencySubstitution {
    substitute(module("com.example:ytdlp-launcher")).using(project(":launcher"))
  }
}


include(":app")
