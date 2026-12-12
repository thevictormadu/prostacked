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
        bundledPlugin("org.jetbrains.plugins.terminal")
        pluginVerifier()
    }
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
    providers.gradleProperty("liveRoot").orNull?.let { args(it) }
    if (providers.gradleProperty("demo").getOrElse("false").toBoolean()) {
        args(project.layout.projectDirectory.dir("demo-project").asFile.absolutePath)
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
