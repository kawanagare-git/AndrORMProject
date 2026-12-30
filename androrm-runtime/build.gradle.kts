// ＜androrm-runtime/build.gradle.kts＞

import com.vanniktech.maven.publish.AndroidSingleVariantLibrary
import org.gradle.api.component.AdhocComponentWithVariants
import org.jetbrains.dokka.gradle.tasks.DokkaGeneratePublicationTask
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    // Maven Central公開用
    id("com.vanniktech.maven.publish")
    // dokka
    id("org.jetbrains.dokka")
}
group = providers.gradleProperty("andrormGroup").get()
version = providers.gradleProperty("andrormVersion").get()

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

android {
    namespace = "jp.pgw.lab78.androrm.runtime"
    compileSdk = 34

    defaultConfig {
        minSdk = 24

        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17

        // LocalDate／LocalTime／LocalDateTime対応
        isCoreLibraryDesugaringEnabled = true
    }

    /*
     * 既存のUnit Testが使用している共通テスト支援コード。
     * Unit Testをruntimeへ移動した際に使用する。
     */
    sourceSets {
        getByName("test") {
            java.srcDir(
                rootProject.file("test-support/src/test/kotlin")
            )
        }
    }
}

dependencies {
    /*
     * SelectEntity、InsertEntityなどはruntimeの公開APIに現れるため、
     * 利用側にも公開されるapi依存とする。
     */
    api(project(":androrm-common"))

    /*
     * shared-libraryはruntime内部だけで使用する。
     */
    implementation(project(":shared-library"))

    // Kotlinリフレクション
    implementation(libs.kotlin.reflect)

    // java.timeなどの新しいJava API対応
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    // Unit Test：JUnit 5
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)

    // 既存JUnit 4テストとの互換
    testImplementation(libs.junit)
    testRuntimeOnly(libs.junit.vintage.engine)

    // Mockito
    testImplementation(libs.mockito.core)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()

    systemProperty("file.encoding", "UTF-8")

    jvmArgs(
        "-Dfile.encoding=UTF-8",
        "-Dsun.stdout.encoding=UTF-8",
        "-Dsun.stderr.encoding=UTF-8",
    )
}

// Android 標準の生成処理を経由せず、runtime の Dokka HTML だけを公開用 JAR に収録する。
val javaDocReleaseJar by tasks.registering(Jar::class) {
    archiveClassifier.set("javadoc")
    from(tasks.named<DokkaGeneratePublicationTask>("dokkaGeneratePublicationHtml").flatMap { it.outputDirectory })
}

// Maven と Gradle Module Metadata の双方に、同じ Javadoc JAR を登録する。
// 既存の release 用ドキュメントのバリアント名と属性を維持する。
val releaseJavadocElements = configurations.create("releaseVariantReleaseJavaDocPublication") {
    isCanBeResolved = false
    isCanBeConsumed = true
    attributes {
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.DOCUMENTATION))
        attribute(DocsType.DOCS_TYPE_ATTRIBUTE, objects.named(DocsType.JAVADOC))
        attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.EXTERNAL))
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
    }
    outgoing.artifact(javaDocReleaseJar)
}
components.withType<AdhocComponentWithVariants>().configureEach {
    if (name == "release") {
        addVariantsFromConfiguration(releaseJavadocElements) { mapToOptional() }
    }
}

mavenPublishing {
    configure(AndroidSingleVariantLibrary(variant = "release", sourcesJar = true, publishJavadocJar = false))
    publishToMavenCentral()
    signAllPublications()
    pom {
        name = "AndrORM Runtime"
        description =
            "Android runtime library for building and executing AndrORM queries."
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