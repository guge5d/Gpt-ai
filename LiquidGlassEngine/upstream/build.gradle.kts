plugins {
  alias(libs.plugins.android.application) apply false
  alias(libs.plugins.android.library) apply false
  alias(libs.plugins.kotlin.jvm) apply false
  alias(libs.plugins.kotlin.compose) apply false
}

subprojects {
  group = providers.gradleProperty("GROUP").get()
  version = providers.gradleProperty("VERSION").get()

  // Every library is published the same way: to the local Maven repository (which is what JitPack reads), or to GitHub
  // Packages for whoever has set the two variables. Nothing is published unless one of the publish tasks is called.
  plugins.withId("maven-publish") {
    extensions.configure<PublishingExtension> {
      publications.register<MavenPublication>("release") {
        artifactId = "liquid-glass-${project.name}"
        afterEvaluate { from(components[if (plugins.hasPlugin("com.android.library")) "release" else "java"]) }
        pom {
          name = "liquid-glass-${project.name}"
          description = "Glass that bends what lies behind it, for Android."
          url = "https://github.com/MrFruitDude/liquid-glass"
          licenses { license { name = "MIT"; url = "https://opensource.org/license/mit" } }
        }
      }
      repositories.maven {
        name = "GitHubPackages"
        url = uri("https://maven.pkg.github.com/MrFruitDude/liquid-glass")
        credentials {
          username = System.getenv("GITHUB_ACTOR")
          password = System.getenv("GITHUB_TOKEN")
        }
      }
    }
  }
}
