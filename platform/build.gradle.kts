import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
}

kotlin {
    // Java.nio code (JvmFs) is shared by desktop and Android in `jvmShared`. The AGP KMP library target is not a
    // KotlinAndroidTarget, so it is matched by name instead of withAndroidTarget().
    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("jvmShared") {
                withJvm()
                withCompilations { it.target.name == "android" }
            }
        }
    }

    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    android {
        namespace = "io.github.alalkipgen.autoflow.platform"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":core"))
        }
        // DPAPI (CryptProtectData) for the API key. Desktop only; Android uses its Keystore.
        named("desktopMain").dependencies {
            implementation(libs.jna.platform)
        }
        // On-device speech (sherpa-onnx's Java API, the same classes on Android and desktop). Desktop gets the
        // engine for the OS it is built on (the Windows installer is built on Windows); Android takes the arm64-v8a
        // libraries from the AAR in :app-android.
        // JNA for ONNX Runtime's C API on sherpa-onnx's own runtime (SharedOrt) — the same classes on Android
        // (its arm64-v8a libjnidispatch.so comes from the JNA AAR in :app-android) and desktop.
        named("jvmSharedMain").dependencies {
            implementation(libs.sherpa.onnx.jvm)
            implementation(libs.jna)
            // Voice removal is a render-queue task (`:media` InProcessTask, ffmpeg in and out).
            implementation(project(":media"))
            // Link import: YFT's YouTube / Facebook / TikTok / Instagram / VK readers and the YouTube player-script runner (qjs).
            implementation(libs.yft.core.model)
            implementation(libs.yft.extractor.api)
            implementation(libs.yft.extractor.sites)
            implementation(libs.yft.youtube.solver)
            implementation(libs.kotlinx.coroutines.core)
        }
        named("desktopMain").dependencies {
            runtimeOnly(if (System.getProperty("os.name").startsWith("Windows")) libs.sherpa.onnx.native.win.x64 else libs.sherpa.onnx.native.linux.x64)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
        // On-device OCR gate bench: the app's own subtitle burn and OCR strips (`:media`) for the on-device half; tests only.
        named("desktopTest").dependencies {
            implementation(project(":media"))
        }
    }
}

// Sherpa-onnx's C API (vocal separation, its Java API has none): only libsherpa-onnx-c-api from the
// release's library archive for the OS this is built on (pinned in gradle/verification-metadata.xml); it links to the
// ONNX Runtime the Java API's native jar loads (the same file). Android takes its copy from the AAR in :app-android.
val sherpaCApi: Configuration by configurations.creating { isTransitive = false }
dependencies {
    val os = if (System.getProperty("os.name").startsWith("Windows")) "win-x64-shared-MT-Release-lib" else "linux-x64-shared-lib"
    sherpaCApi("com.k2fsa.sherpa.onnx:sherpa-onnx:${libs.versions.sherpa.onnx.get()}:$os@tar.bz2")
}
val sherpaCApiLib = tasks.register<Sync>("sherpaCApiLib") {
    from({ tarTree(resources.bzip2(sherpaCApi.singleFile)) }) {
        include("*/lib/libsherpa-onnx-c-api.so", "*/lib/sherpa-onnx-c-api.dll")
        eachFile { path = "sherpa-onnx-c-api/$name" }
        includeEmptyDirs = false
    }
    into(layout.buildDirectory.dir("generated/sherpa-c-api"))
}
kotlin.sourceSets.named("desktopMain") { resources.srcDir(sherpaCApiLib) }

tasks.withType<Test>().configureEach {
    // Clipboard, browser and file dialogs must report Unsupported in tests, never open real windows.
    systemProperty("java.awt.headless", "true")
    // Burmese file names need a UTF-8 file-name encoding on Linux (a POSIX locale cannot encode them; Windows can).
    environment("LC_ALL", "C.UTF-8")
}

// Explicit offline copy-only recovery, using the same migration as the app. Never run automatically.
val desktopMain = kotlin.targets.getByName("desktop").compilations.getByName("main")
tasks.register<JavaExec>("recoverV1Copy") {
    group = "application"
    description = "Recover an original v1 backup into a separate, non-existing project folder"
    dependsOn(desktopMain.compileTaskProvider)
    classpath(desktopMain.output.allOutputs, desktopMain.runtimeDependencyFiles)
    mainClass.set("io.github.alalkipgen.autoflow.platform.RecoverV1Copy")
    args(providers.gradleProperty("recoverySource").orElse("").get(), providers.gradleProperty("recoveryDestination").orElse("").get())
}

