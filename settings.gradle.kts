pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }
// Lets Gradle provision the JDK 21 toolchain when only a newer JDK is installed.
plugins { id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0" }
rootProject.name = "prostacked"
