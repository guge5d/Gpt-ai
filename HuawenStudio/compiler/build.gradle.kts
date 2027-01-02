plugins {
    kotlin("jvm") version "1.9.24"
    application
}
group = "dev.huawen"
version = "0.1.0"
repositories { mavenCentral() }
kotlin { jvmToolchain(17) }
dependencies {
    testImplementation(kotlin("test-junit5"))
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine:5.10.2")
}
tasks.test { useJUnitPlatform() }
application { mainClass.set("dev.huawen.compiler.HuaCompilerKt") }
