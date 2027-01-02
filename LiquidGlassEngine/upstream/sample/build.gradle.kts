plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
}

android {
  namespace = "io.github.mrfruitdude.liquidglass.sample"
  compileSdk { version = release(36) { minorApiLevel = 1 } }
  defaultConfig {
    applicationId = "io.github.mrfruitdude.liquidglass.sample"
    minSdk = 24
    targetSdk = 36
    versionCode = 1
    versionName = providers.gradleProperty("VERSION").get()
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures { compose = true }
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all {
        it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
        // Where the pictures of the README are written, see PicturesTest.
        it.systemProperty("pictures", rootProject.file("docs/images").path)
        // And its films, see FilmsTest: only with -Pfilms=folder.
        it.systemProperty("films", providers.gradleProperty("films").map { f -> rootProject.file(f).path }.getOrElse(""))
        it.maxHeapSize = "2g"
      }
    }
  }
}

dependencies {
  implementation(project(":compose"))
  implementation(project(":views"))
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.foundation)
  testImplementation(libs.junit)
  testImplementation(libs.robolectric)
}
