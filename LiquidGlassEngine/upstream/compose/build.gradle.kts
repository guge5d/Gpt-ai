plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.kotlin.compose)
  `maven-publish`
}

android {
  namespace = "io.github.mrfruitdude.liquidglass.compose"
  compileSdk { version = release(36) { minorApiLevel = 1 } }
  defaultConfig { minSdk = 24 }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  publishing { singleVariant("release") { withSourcesJar() } }
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all { it.systemProperty("robolectric.pixelCopyRenderMode", "hardware") }
    }
  }
}

kotlin { explicitApi() }

dependencies {
  api(project(":engine"))
  api(platform(libs.androidx.compose.bom))
  api(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.foundation)
  testImplementation(libs.junit)
  testImplementation(libs.robolectric)
}
