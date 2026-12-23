import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType

plugins {
    kotlin("jvm") version "2.4.21"
    id("org.jetbrains.intellij.platform") version "2.20.1"
    id("com.gradleup.shadow") version "9.6.1" apply false
}
group = "dev.prostacked"
version = "0.3.1"
repositories {
    mavenCentral()
    intellijPlatform { defaultRepositories() }
}
// Compile against the oldest supported platform so newer-only APIs fail at build time.
val minimumVersion = "2025.1"
// Newest platform verified in CI.
val latestVersion = "2026.3.1"
// IDEs ship their own, sometimes stripped, jsvg. Relocate ours so neither copy can shadow the other.
val jsvg: Configuration by configurations.creating { isTransitive = false }
val shadedJsvg = tasks.register<com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar>("shadedJsvg") {
    configurations.set(listOf(jsvg))
    archiveBaseName.set("jsvg-relocated")
    archiveClassifier.set("")
    destinationDirectory.set(layout.buildDirectory.dir("shaded"))
    relocate("com.github.weisj.jsvg", "dev.prostacked.shaded.jsvg")
    exclude("META-INF/versions/**/module-info.class", "module-info.class")
}
dependencies {
    jsvg("com.github.weisj:jsvg:2.2.0")
    intellijPlatform {
        val platformPath = providers.gradleProperty("localPlatform").orNull
        if (platformPath != null) local(platformPath) else intellijIdeaCommunity(minimumVersion)
        bundledPlugin("Git4Idea")
        bundledPlugin("org.jetbrains.plugins.terminal")
        pluginVerifier()
    }
    implementation(files(shadedJsvg))
    implementation("com.google.code.gson:gson:2.13.2")
    implementation("org.commonmark:commonmark:0.24.0")
    implementation("org.commonmark:commonmark-ext-gfm-tables:0.24.0")
    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.12.2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    // IntelliJ's JUnit 5 session listener also loads junit.framework.TestCase.
    testRuntimeOnly("junit:junit:4.13.2")
}
kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
        // Without compatibility bridges, overriding platform interfaces doesn't call their internal default methods.
        jvmDefault.set(org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode.NO_COMPATIBILITY)
        // 2025.1 bundles Kotlin stdlib 2.1.10; never call newer stdlib APIs.
        languageVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_1)
        apiVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_1)
    }
}
java { sourceCompatibility = JavaVersion.VERSION_21; targetCompatibility = JavaVersion.VERSION_21 }
tasks.test {
    useJUnitPlatform()
    // Newer platforms need a newer runtime, e.g. -PlocalPlatform=<IDE>/Contents -PtestJavaVersion=25.
    providers.gradleProperty("testJavaVersion").orNull?.let { version ->
        javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(version.toInt())) })
    }
}
intellijPlatform {
    pluginConfiguration {
        name = "ProStacked - GitHub PRs, Stacks & AI Review"
        version = project.version.toString()
        ideaVersion { sinceBuild = "251" }
    }
    pluginVerification {
        ides {
            when {
                providers.gradleProperty("verifyBaseline").orNull == "true" -> {
                    current()
                    create(IntelliJPlatformType.IntellijIdeaCommunity, "2025.2")
                    create(IntelliJPlatformType.IntellijIdea, "2025.3")
                    create(IntelliJPlatformType.Rider, "2025.1")
                    create(IntelliJPlatformType.IntellijIdea, latestVersion)
                    create(IntelliJPlatformType.Rider, latestVersion)
                }
                providers.gradleProperty("localPlatform").isPresent -> current()
                else -> recommended()
            }
        }
    }
}

tasks.runIde {
    providers.gradleProperty("liveRoot").orNull?.let { args(it) }
    if (providers.gradleProperty("demo").getOrElse("false").toBoolean()) {
        // Demo data applies only to this folder; other projects opened in the sandbox use real GitHub data.
        val demoProject = project.layout.projectDirectory.dir("demo-project").asFile.absolutePath
        systemProperty("prostacked.demo", demoProject)
        args(demoProject)
    }
}

// Explicit opt-in: uses real credentials and a Copilot request. Never part of test/check.
tasks.register<JavaExec>("liveIntegration") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("dev.prostacked.core.LiveIntegrationSmoke")
    doFirst {
        args(providers.gradleProperty("liveRoot").get(), providers.gradleProperty("livePr").get(),
            layout.buildDirectory.dir("reports/live-integration").get().asFile.absolutePath)
        providers.gradleProperty("liveContext").orNull?.let { args(it) }
    }
}

// Explicit read-only timing comparison using real GitHub authentication; no AI requests.
tasks.register<JavaExec>("benchmarkReviewLoading") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("dev.prostacked.core.ReviewLoadingBenchmark")
    doFirst { args(providers.gradleProperty("liveRoot").get(), providers.gradleProperty("livePr").get()) }
}

// Explicit opt-in: analyze existing GitHub conversations with real AI; no edits or publication.
tasks.register<JavaExec>("liveFeedbackIntegration") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("dev.prostacked.core.LiveFeedbackSmoke")
    doFirst { args(providers.gradleProperty("liveRoot").get(), providers.gradleProperty("livePr").get(),
        layout.buildDirectory.dir("reports/live-feedback").get().asFile.absolutePath) }
}

// Include the project license in the distributed plugin JAR.
tasks.processResources { from("LICENSE") { into("META-INF") } }
