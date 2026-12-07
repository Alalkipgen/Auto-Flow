import java.io.File
import java.util.Base64
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose.multiplatform)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":ui"))
    // The app module binds the platform implementations for :ui and :ai (docs/ARCHITECTURE.md Modules: app-* → ui → …).
    implementation(project(":core"))
    implementation(project(":ai"))
    implementation(project(":media"))
    implementation(project(":platform"))
    implementation(compose.desktop.currentOs)
    // Dispatchers.Main on desktop: :ui models use MainScope; without this the packaged app dies at start
    // with "Module with the Main dispatcher is missing". Same version as kotlinx-coroutines-core.
    implementation(libs.kotlinx.coroutines.swing)
    testImplementation(libs.kotlin.test)
}

// Built-in Burmese fonts: fonts/*.ttf.b64 are base64 text; decoded here into build/generated/fonts/fonts/*.ttf.
val decodeBuiltInFonts = tasks.register("decodeBuiltInFonts") {
    val src = rootProject.layout.projectDirectory.dir("fonts")
    val out = layout.buildDirectory.dir("generated/fonts/fonts")
    inputs.dir(src)
    outputs.dir(out)
    doLast {
        val dir = out.get().asFile
        dir.deleteRecursively()
        dir.mkdirs()
        val fonts = src.asFile.listFiles { f -> f.name.endsWith(".ttf.b64") }.orEmpty()
        // A package without its Burmese fonts would render boxes: no fonts, or one that is not TrueType, fails the build.
        if (fonts.isEmpty()) throw GradleException("no built-in fonts (*.ttf.b64) in ${src.asFile}")
        fonts.forEach { f ->
            val ttf = Base64.getMimeDecoder().decode(f.readText().trim())
            if (ttf.size < 4 || ttf[0] != 0.toByte() || ttf[1] != 1.toByte() || ttf[2] != 0.toByte() || ttf[3] != 0.toByte()) {
                throw GradleException("${f.name} does not decode to a TrueType font")
            }
            File(dir, f.name.removeSuffix(".b64")).writeBytes(ttf)
        }
    }
}

// Real packaged identity for Settings/About; a local build is labelled local, never a guessed commit.
val desktopVersion = "1.0.2"
val desktopSha = providers.gradleProperty("gitSha").orElse(providers.environmentVariable("GITHUB_SHA")).getOrElse("local")
val writeBuildIdentity = tasks.register("writeBuildIdentity") {
    val out = layout.buildDirectory.file("generated/build-info/build.txt")
    val identity = "$desktopVersion ($desktopSha)\n"
    inputs.property("version", desktopVersion)
    inputs.property("source", desktopSha)
    outputs.file(out)
    doLast {
        out.get().asFile.apply { parentFile.mkdirs(); writeText(identity) }
    }
}

// Ship config/models.json on the classpath as /config/models.json; Settings can point at an override file.
tasks.named<ProcessResources>("processResources") {
    from(rootProject.layout.projectDirectory.file("config/models.json")) { into("config") }
    // config/tools.json: tool project tunables, as /config/tools.json.
    from(rootProject.layout.projectDirectory.file("config/tools.json")) { into("config") }
    // config/speech.json: numbers-as-words units and currency, as /config/speech.json.
    from(rootProject.layout.projectDirectory.file("config/speech.json")) { into("config") }
    // config/audio-check.json: AudioCheck thresholds, as /config/audio-check.json.
    from(rootProject.layout.projectDirectory.file("config/audio-check.json")) { into("config") }
    // config/lint.json: Burmese lint word lists and limits, as /config/lint.json.
    from(rootProject.layout.projectDirectory.file("config/lint.json")) { into("config") }
    // config/pronouns.json: the Burmese pronoun table and lint L11's words, as /config/pronouns.json.
    from(rootProject.layout.projectDirectory.file("config/pronouns.json")) { into("config") }
    // config/lexicon-starter.json: the starter pronunciations ✨ Suggest pronunciations offers first.
    from(rootProject.layout.projectDirectory.file("config/lexicon-starter.json")) { into("config") }
    // config/denoise/: RNNoise's model and its BSD-3 licence, as /config/denoise/*.
    from(rootProject.layout.projectDirectory.dir("config/denoise")) { into("config/denoise") }
    // Built-in Burmese fonts, as /config/fonts/*.ttf.
    from(decodeBuiltInFonts) { into("config/fonts") }
    from(writeBuildIdentity) { into("config") }
    // Every library, model, font and service with its licence, as /licenses/THIRD-PARTY.md.
    from(rootProject.layout.projectDirectory.file("docs/THIRD-PARTY.md")) { into("licenses") }
}

compose.desktop {
    application {
        mainClass = "io.github.alalkipgen.autoflow.desktop.MainKt"
        nativeDistributions {
            // A real Windows EXE installer built by jpackage + WiX on Windows (CI job
            // `windows-installer`). jpackage cannot cross-build it, so `packageExe` only works on a Windows host.
            // The Linux package is a .deb (`packageDeb` on a Linux host with dpkg-deb + fakeroot; CI job
            // `linux-deb` installs, launches and removes it).
            targetFormats(TargetFormat.Exe, TargetFormat.Deb)
            packageName = "AutoFlow"
            // Same as app-android versionName (an upgrade from the stale 0.2.0; Windows: MAJOR.MINOR.BUILD).
            packageVersion = desktopVersion
            description = "Auto Flow"
            vendor = "Auto Flow"
            windows {
                // The owner's logo (docs/brand/) for the EXE, installer, Start menu and desktop shortcut.
                iconFile.set(project.file("icons/AutoFlow.ico"))
                menuGroup = "Auto Flow"
                // Per-user install (no admin/UAC prompt) into %LOCALAPPDATA%\AutoFlow, Start menu + desktop
                // shortcut. User data stays in ~/.autoflow and is never removed by uninstall.
                perUserInstall = true
                menu = true
                shortcut = true
                // Fixed forever so future installer versions upgrade in place.
                upgradeUuid = "5f0c6a3e-2b8d-4c1e-9a77-3d6b1f0e8c42"
            }
            linux {
                // `autoflow` in /opt/autoflow with a menu entry; user data stays in ~/.autoflow (never packaged,
                // never removed by `apt remove`). Playback needs the user's own VLC 3.0.x, as on Windows.
                packageName = "autoflow"
                iconFile.set(project.file("icons/AutoFlow-Logo-512.png")) // the menu entry's icon
                debMaintainer = "Auto Flow <noreply@github.com>"
                menuGroup = "AudioVideo"
                appCategory = "AudioVideo"
                shortcut = true
            }
        }
    }
}
