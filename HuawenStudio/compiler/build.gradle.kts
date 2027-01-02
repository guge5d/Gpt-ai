import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import org.gradle.api.tasks.compile.JavaCompile

plugins {
    kotlin("jvm") version "1.9.24"
    application
}
group = "dev.huawen"
version = "0.3.1"
repositories { mavenCentral() }
kotlin { jvmToolchain(21) }
tasks.withType<KotlinCompile>().configureEach { kotlinOptions.jvmTarget = "17" }
tasks.withType<JavaCompile>().configureEach { options.release.set(17) }
dependencies {
    testImplementation(kotlin("test-junit5"))
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine:5.10.2")
}
tasks.test { useJUnitPlatform() }
application { mainClass.set("dev.huawen.compiler.HuaCompilerKt") }
