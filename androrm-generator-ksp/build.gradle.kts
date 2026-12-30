// ＜androrm-generator-ksp/build.gradle.kts＞
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

plugins {
    id("org.jetbrains.kotlin.jvm")
    alias(libs.plugins.ksp)
    // Maven Central公開用
    id("com.vanniktech.maven.publish")
    // dokka
    id("org.jetbrains.dokka")
}
group = providers.gradleProperty("andrormGroup").get()
version = providers.gradleProperty("andrormVersion").get()

// Kotlin JVM 設定
extensions.configure<KotlinJvmProjectExtension>("kotlin") {
    jvmToolchain(17)
}

dependencies {
    // === 自作モジュール ===
    implementation(project(":androrm-common"))
    implementation(project(":shared-library"))

    // === KSP / KotlinPoet ===
    implementation(libs.symbol.processing.api)
    implementation(libs.kotlinpoet)
    implementation(libs.kotlinpoet.ksp)
}

subprojects {
    pluginManager.apply("io.gitlab.arturbosch.detekt")

    dependencies {
        add("detektPlugins", "io.gitlab.arturbosch.detekt:detekt-formatting:1.23.8")
        add("detektPlugins", project(":androrm-detekt-rules"))
    }
}

// === KSP 出力ソースを明示的に追加 ===
extensions.configure<KotlinJvmProjectExtension>("kotlin") {
    sourceSets["main"].kotlin.srcDir("build/generated/ksp/main/kotlin")
}

tasks.withType<io.gitlab.arturbosch.detekt.Detekt>().configureEach {
    enabled = false
}

dependencies {
    testImplementation(kotlin("test"))
    testImplementation(libs.junit.jupiter.api)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.junit.jupiter.params)
    testImplementation(libs.mockito.core)
    testImplementation(libs.mockito.kotlin)
}

// Maven 公開には従来の jar を使用する。開発専用 JAR は app からだけ明示的に参照する。
val developmentJar by tasks.registering(Jar::class) {
    destinationDirectory.set(layout.buildDirectory.dir("development"))
    archiveClassifier.set("development")
    from(sourceSets["main"].output)
    manifest.attributes("AndrORM-KSP-Development" to "true")
}

configurations.create("developmentKsp") {
    isCanBeConsumed = true
    isCanBeResolved = false
    extendsFrom(configurations.implementation.get(), configurations.runtimeOnly.get())
    outgoing.artifact(developmentJar)
}

// 開発専用 JAR をテストのクラスパスに載せ、通常のテストと分離して検証する。
val testDevelopmentLogging by tasks.registering(Test::class) {
    group = "verification"
    description = "開発用 KSP の全レベル記録を検証する。"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = files(developmentJar, sourceSets["test"].output, configurations.testRuntimeClasspath)
    useJUnitPlatform { includeTags("developmentKsp") }
}

tasks.test {
    dependsOn(testDevelopmentLogging)
    useJUnitPlatform { excludeTags("developmentKsp") }
}
mavenPublishing {
    publishToMavenCentral()
    signAllPublications()

    pom {
        name = "AndrORM KSP Generator"
        description =
            "KSP processor that generates projection entities for AndrORM."
        inceptionYear = "2025"
        url = "https://github.com/kawanagare-git/AndrORMProject"


        licenses {
            license {
                name = "MIT License"
                url = "https://opensource.org/license/mit"
                distribution = "repo"
            }
        }

        developers {
            developer {
                id = "kawanagare-git"
                name = "Masahiro Inoue"
                email = "maspost0083@hotmail.com"
                url = "https://github.com/kawanagare-git"
            }
        }

        scm {
            url = "https://github.com/kawanagare-git/AndrORMProject"
            connection =
                "scm:git:https://github.com/kawanagare-git/AndrORMProject.git"
            developerConnection =
                "scm:git:ssh://git@github.com/kawanagare-git/AndrORMProject.git"
        }
    }
}