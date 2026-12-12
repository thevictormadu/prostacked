plugins {
    kotlin("jvm") version "2.4.21"
    id("org.jetbrains.intellij.platform") version "2.20.1"
}
group = "dev.prostacked"
version = "0.1.0"
repositories {
    mavenCentral()
    intellijPlatform { defaultRepositories() }
}
dependencies {
    intellijPlatform {
        val platformPath = providers.gradleProperty("localPlatform").orNull
        if (platformPath != null) local(platformPath) else rider("2026.1.4")
        bundledPlugin("Git4Idea")
        pluginVerifier()
    }
    implementation("com.google.code.gson:gson:2.13.2")
    implementation("org.commonmark:commonmark:0.24.0")
    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.12.2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
        // Read newer Rider SDK metadata while retaining the plugin's older Kotlin API baseline.
        languageVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_2)
        apiVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_2)
    }
}
java { sourceCompatibility = JavaVersion.VERSION_21; targetCompatibility = JavaVersion.VERSION_21 }
tasks.test { useJUnitPlatform() }
intellijPlatform {
    pluginConfiguration {
        name = "ProStacked"
        version = project.version.toString()
        ideaVersion { sinceBuild = "261.26222.60" }
    }
    pluginVerification { ides { if (providers.gradleProperty("localPlatform").isPresent) current() else recommended() } }
}

tasks.runIde {
    systemProperty("prostacked.demo", providers.gradleProperty("demo").getOrElse("false"))
    if (providers.gradleProperty("demo").getOrElse("false").toBoolean()) {
        args(project.layout.projectDirectory.dir("demo-project").asFile.absolutePath)
    }
}
