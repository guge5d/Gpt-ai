plugins {
  alias(libs.plugins.android.library)
  `maven-publish`
}

android {
  namespace = "io.github.mrfruitdude.liquidglass.engine"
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
  api(project(":core"))
  implementation("androidx.annotation:annotation:1.9.1")
  testImplementation(libs.junit)
  testImplementation(libs.robolectric)
}
