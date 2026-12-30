// ＜app/build.gradle.kts＞
import com.android.build.api.artifact.ScopedArtifact
import com.android.build.api.variant.ScopedArtifacts
import com.google.devtools.ksp.gradle.KspAATask
import io.gitlab.arturbosch.detekt.Detekt
import org.gradle.api.file.FileSystemOperations
import org.gradle.process.ExecOperations
import java.io.InputStream
import java.util.jar.JarEntry
import java.util.jar.JarFile
import java.util.jar.JarOutputStream
import javax.inject.Inject
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    kotlin("android")
    kotlin("kapt")
    alias(libs.plugins.ksp)

    // detekt プラグイン
    id("io.gitlab.arturbosch.detekt")
}

val aspectjVersion = "1.9.25.1"
val aspectjTools by configurations.creating

dependencies {
    implementation(project(":androrm-runtime"))
    implementation(project(":shared-library"))
    implementation(project(":androrm-common"))
    // 本プロジェクト内の解析に限り、全レベルをファイルに残す開発用 KSP を使う。
    ksp(project(path = ":androrm-generator-ksp", configuration = "developmentKsp"))
    kspAndroidTest(project(path = ":androrm-generator-ksp", configuration = "developmentKsp"))

    implementation(libs.core.ktx.v1131)

    debugImplementation(libs.aspectjrt)
    aspectjTools(libs.aspectjtools)
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

android {
    namespace = "jp.pgw.lab78.androrm"
    compileSdk = 34

    defaultConfig {
        applicationId = "jp.pgw.lab78.androrm"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        compose = false
    }

    packaging {
        resources {
            excludes += "kotlin/internal/internal.kotlin_builtins"
        }
    }
}

// --------------------------------------------------------
// 依存関係設定
// --------------------------------------------------------
dependencies {
    // Kotlin 標準ライブラリ
    implementation(kotlin("stdlib"))

    // リフレクション
    implementation(libs.kotlin.reflect)

    // Material Components
    implementation(libs.material)

    // ==== インストルメンテーションテスト（Android） ====
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.runner)
    androidTestImplementation(libs.ext.junit)
    androidTestImplementation(libs.mockito.android)
    androidTestImplementation(libs.espresso.core)
}

// JSR-310（ThreeTen） API 対応
dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)
}

//// AndrORM の detekt ルール
// ==========================================================
// detekt 共通設定（main + androidTest）
// ==========================================================
detekt {
    buildUponDefaultConfig = true
    config.setFrom("$rootDir/config/detekt/detekt.yml")
}

// detekt の全タスクに共通設定を適用
tasks.withType<Detekt>().configureEach {
    // Detekt 実行前に必ず logs ディレクトリを作る
    doFirst {
        val logDir = file("$projectDir/logs")
        if (!logDir.exists()) {
            logDir.mkdirs()
        }
    }

    config.setFrom("$rootDir/config/detekt/detekt.yml")
    // ★ Android プロジェクト対応：全ソースディレクトリを解析対象にする
    setSource(
        files(
            "$projectDir/src/main/java",
            "$projectDir/src/androidTest/java",
        )
    )

    // 解析対象ファイル
    include("**/*.kt", "**/*.kts", "**/*.java")

    // 除外（ビルドや生成物）
    exclude("**/build/**", "**/generated/**")

    reports {
        html.required.set(true)
        xml.required.set(true)
        txt.required.set(true)
    }
}

// ==========================================================
// AndroidTest だけ detekt
// ==========================================================
tasks.register<Detekt>("detektAndroidTestOnly") {
    description = "Run detekt on Android test sources only"

    setSource(
        files(
            "$projectDir/src/androidTest/java",
        )
    )

    include("**/*.kt", "**/*.kts")
    exclude("**/build/**")

    reports {
        html.required.set(true)
        txt.required.set(true)
    }
}

// ==========================================================
// detekt をビルド時に必ず動かす
// ==========================================================
tasks.named("check") {
    dependsOn(
        "detektAndroidTestOnly", // AndroidTest 専用
        "detekt",               // main + androidTest（共通）
    )
}

tasks.named("assemble") {
    dependsOn("detekt")
}

// 通常の KSP と AndroidTest が同じモジュールのログを上書きしないようにする。
tasks.withType<KspAATask>().configureEach {
    if (name.endsWith("AndroidTestKotlin")) {
        kspConfig.processorOptions.put("androrm.androidTest", "true")
    }
}

/**
 * Debug APK に含まれる AndrORM のクラスをまとめて処理する。
 * コンパイラの出力と公開用のライブラリは書き換えない。
 */
abstract class WeaveDebugAspectJTask : DefaultTask() {
    @get:Inject abstract val execOperations: ExecOperations
    @get:Inject abstract val fileSystemOperations: FileSystemOperations

    /*
     * Android Libraryが公開する複数の成果物から、
     * コンパイル用クラスJARを選択するための属性。
     * 従来の属性指定に代わり、AGP が渡す CLASSES を入力にする。
     */
    @get:Classpath abstract val allJars: ListProperty<RegularFile>
    @get:Classpath abstract val allDirectories: ListProperty<Directory>
    @get:Classpath abstract val toolsClasspath: ConfigurableFileCollection
    @get:Classpath abstract val androidBootClasspath: ConfigurableFileCollection
    @get:Input abstract val showWeaveInfo: Property<Boolean>
    @get:OutputFile abstract val output: RegularFileProperty

    /** AJC の対象と、元のバイト列をそのまま渡す依存クラスを振り分ける。 */
    @TaskAction
    fun weave() {
        val inputDir = temporaryDir.resolve("input")
        val outputDir = temporaryDir.resolve("woven")
        val result = temporaryDir.resolve("classes.jar")
        // AJC の入力・出力を毎回作り直す
        fileSystemOperations.delete { delete(inputDir, outputDir, result) }
        inputDir.mkdirs()
        outputDir.mkdirs()

        val jars = allJars.get().map { it.asFile }
        val directories = allDirectories.get().map { it.asFile }.filter { it.isDirectory }
        val prefix = "jp/pgw/lab78/androrm/"
        val names = mutableSetOf<String>()
        JarOutputStream(result.outputStream().buffered()).use { jar ->
            // 元の class directory を staging input にコピーする
            fun stage(name: String, source: InputStream) {
                if (!name.endsWith(".class") || name.startsWith("META-INF/") ||
                    name == "module-info.class"
                ) return
                require(name.split('/').none { it == ".." } && '\\' !in name) {
                    "不正なクラスのパスです: $name"
                }
                check(names.add(name)) { "Debug クラスが重複しています: $name" }
                if (name.startsWith(prefix)) {
                    val target = inputDir.resolve(name)
                    check(!target.exists()) { "クラスの出力先が重複しています: $name" }
                    target.parentFile.mkdirs()
                    target.outputStream().use { source.copyTo(it) }
                } else {
                    writeClass(jar, name, source)
                }
            }

            directories.forEach { dir ->
                dir.walkTopDown().filter { it.isFile && it.extension == "class" }.forEach { file ->
                    file.inputStream().use { stage(file.relativeTo(dir).invariantSeparatorsPath, it) }
                }
            }
            jars.forEach { file ->
                JarFile(file).use { dependency ->
                    dependency.entries().asSequence().filter { it.name.endsWith(".class") }.forEach { entry ->
                        dependency.getInputStream(entry).use { stage(entry.name, it) }
                    }
                }
            }
            check(inputDir.resolve("${prefix}aop/TraceAspect.class").isFile) {
                "Debug 用の TraceAspect が見つかりません。"
            }

            // AJC が変更しない class も消えないよう、先に入力を出力へコピーする
            inputDir.copyRecursively(outputDir, overwrite = true)

            logger.lifecycle("AspectJ weaving input : ${inputDir.absolutePath}")
            logger.lifecycle("AspectJ weaving output: ${outputDir.absolutePath}")
            val bootPath = androidBootClasspath.asPath
            val fullPath = (androidBootClasspath.files + inputDir + directories + jars)
                .joinToString(File.pathSeparator) { it.absolutePath }
            val ajcArgs = mutableListOf<String>()
            if (showWeaveInfo.get()) ajcArgs += "-showWeaveInfo"
            // TraceAspect 自身も -inpath に含め、別の -aspectpath から重複登録しない。
            ajcArgs += listOf(
                "-inpath", inputDir.absolutePath,
                "-d", outputDir.absolutePath,
                "-classpath", fullPath,
                "-bootclasspath", bootPath,
            )
            // Windows のコマンドライン長に依存しないように、引数を一行ずつ渡す。
            val argumentsFile = temporaryDir.resolve("ajc.args")
            argumentsFile.writeText(ajcArgs.joinToString("\n"), Charsets.UTF_8)
            execOperations.javaexec {
                classpath = toolsClasspath
                mainClass.set("org.aspectj.tools.ajc.Main")
                systemProperty("file.encoding", "UTF-8")
                args("-argfile", argumentsFile.absolutePath)
            }

            // 警告だけで終了した場合も、両方の代表クラスへの適用漏れを検出する。
            for (type in listOf("Select", "Insert")) {
                val file = outputDir.resolve("${prefix}database/$type.class")
                check(file.isFile && file.readBytes().toString(Charsets.ISO_8859_1)
                    .contains("${prefix}aop/TraceAspect")) {
                    "TraceAspect が $type に適用されていません。"
                }
            }
            outputDir.walkTopDown().filter { it.isFile && it.extension == "class" }.forEach { file ->
                file.inputStream().use { writeClass(jar, file.relativeTo(outputDir).invariantSeparatorsPath, it) }
            }
        }
        // AJC 完了後にだけ、元の class directory を置き換える代わりに出力 JAR を確定する。
        val destination = output.get().asFile
        destination.parentFile.mkdirs()
        result.copyTo(destination, overwrite = true)
    }

    /** APK に渡す各クラスの更新日時を固定する。 */
    private fun writeClass(jar: JarOutputStream, name: String, source: InputStream) {
        jar.putNextEntry(JarEntry(name).apply { time = 0L })
        source.copyTo(jar)
        jar.closeEntry()
    }
}

// debug だけ weaving する task
androidComponents {
    val diagnostics = providers.gradleProperty("androrm.aspectj.showWeaveInfo")
        .map { it.toBoolean() }.orElse(false)
    onVariants(selector().withBuildType("debug")) { variant ->
        // AGP が targetCompatibility を確定した後に bootClasspath を取得する。
        val bootFiles = sdkComponents.bootClasspath
        val taskProvider = tasks.register<WeaveDebugAspectJTask>("weaveDebugAspectJ") {
            group = "aspectj"
            description = "Weave AspectJ aspects into debug classes without in-place weaving."
            toolsClasspath.from(aspectjTools)
            androidBootClasspath.from(bootFiles)
            showWeaveInfo.set(diagnostics)
        }
        // Kotlin compile 後に weaving する
        // Java compile task が存在する場合だけ依存する
        // Java compile task が存在する場合だけ weaving 後続にする
        // AGP がコンパイル済みの入力と DEX への出力を接続する。
        variant.artifacts.forScope(ScopedArtifacts.Scope.ALL)
            .use(taskProvider)
            .toTransform(
                ScopedArtifact.CLASSES,
                WeaveDebugAspectJTask::allJars,
                WeaveDebugAspectJTask::allDirectories,
                WeaveDebugAspectJTask::output,
            )
    }
}

// ==========================================================
// AndroidTest 実行前に AndrORM detekt ルールを実行する
// ==========================================================
tasks.register("andrormDetektCheckBeforeTest") {
    description = "Run AndrORM detekt rules before android tests."
    group = "verification"

    dependsOn(
        "detektAndroidTestOnly",
    )
}

tasks.matching {
    it.name == "connectedDebugAndroidTest"
}.configureEach {
    dependsOn("andrormDetektCheckBeforeTest")
}

// KSP にモジュールディレクトリを渡す
ksp {
    arg("androrm.moduleDir", project.projectDir.absolutePath)
    arg("androrm.ksp.consoleLogLevel", "WARN")
}