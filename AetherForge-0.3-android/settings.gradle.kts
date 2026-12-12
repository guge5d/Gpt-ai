pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); mavenCentral() } }
rootProject.name = "AetherForge03"
include(":app", ":worldgen")
project(":worldgen").projectDir = file("../AetherForge-0.3-worldgen")
