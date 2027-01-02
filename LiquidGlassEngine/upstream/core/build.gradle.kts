plugins {
  alias(libs.plugins.kotlin.jvm)
  `java-library`
  `maven-publish`
}

java {
  sourceCompatibility = JavaVersion.VERSION_11
  targetCompatibility = JavaVersion.VERSION_11
  withSourcesJar()
}

kotlin {
  explicitApi()
  compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11 }
}

dependencies { testImplementation(libs.junit) }
