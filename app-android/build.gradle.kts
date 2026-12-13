import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.Base64
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

// CI passes the run number and commit; a stable signing key comes from Actions secrets (never committed).
val ciVersionCode = providers.gradleProperty("versionCode").orNull?.toIntOrNull() ?: 1
val gitSha = providers.gradleProperty("gitSha").orNull ?: "local"
val keystoreFile = providers.environmentVariable("ANDROID_KEYSTORE_FILE").orNull?.takeIf { file(it).isFile }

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

// The third-party notice list (docs/THIRD-PARTY.md) as assets licenses/THIRD-PARTY.md, beside the others.
val thirdPartyNotice = tasks.register<Copy>("thirdPartyNotice") {
    from(rootProject.layout.projectDirectory.file("docs/THIRD-PARTY.md"))
    into(layout.buildDirectory.dir("generated/notices/licenses"))
}

// The voice gate's lines (docs/perf/voice-bench) as assets voice-bench/*.txt, for Self-test "My voice: 10 minutes".
val voiceBenchLines = tasks.register<Copy>("voiceBenchLines") {
    from(rootProject.layout.projectDirectory.dir("docs/perf/voice-bench")) { include("sentences.my.txt", "tts-lines.my.txt") }
    into(layout.buildDirectory.dir("generated/voice-bench/voice-bench"))
}

// The on-device engine's arm64-v8a libraries (JNI + ONNX Runtime) from the sherpa-onnx AAR. Its Java classes
// come once, from the JVM jar in :platform (the same API), so only the two .so files are taken; the C API and the other
// ABIs stay out of the APK.
// JNA's arm64-v8a libjnidispatch.so from its AAR the same way (the classes come from the JNA jar in :platform;
// the jar's desktop libraries are left out of the APK below), for ONNX Runtime's C API on that one libonnxruntime.so.
// The Quick run's emulator gate builds with -Pautoflow.emulatorAbi=x86_64: that ABI's engine and JNA libraries join the
// debug APK so it installs on an x86_64 emulator (the bundled ffmpeg stays arm64-v8a only).
val emulatorAbi: String? = providers.gradleProperty("autoflow.emulatorAbi").orNull
val sherpaAar: Configuration by configurations.creating { isTransitive = false }
val jnaAar: Configuration by configurations.creating { isTransitive = false }
val sherpaJniLibs = tasks.register<Sync>("sherpaJniLibs") {
    from({ zipTree(sherpaAar.singleFile) }) {
        // + sherpa-onnx's C API (vocal separation), linked to the same libonnxruntime.so.
        include("jni/arm64-v8a/libsherpa-onnx-jni.so", "jni/arm64-v8a/libonnxruntime.so", "jni/arm64-v8a/libsherpa-onnx-c-api.so")
        emulatorAbi?.let { include("jni/$it/libsherpa-onnx-jni.so", "jni/$it/libonnxruntime.so", "jni/$it/libsherpa-onnx-c-api.so") }
        eachFile { path = path.removePrefix("jni/") }
        includeEmptyDirs = false
    }
    from({ zipTree(jnaAar.singleFile) }) {
        include("jni/arm64-v8a/libjnidispatch.so")
        emulatorAbi?.let { include("jni/$it/libjnidispatch.so") }
        eachFile { path = path.removePrefix("jni/") }
        includeEmptyDirs = false
    }
    into(layout.buildDirectory.dir("generated/sherpa-jni"))
}

// quickjs-ng's qjs v0.18.0 (MIT) as jniLibs <abi>/libqjs.so: link import runs YouTube's player script in it. The pinned
// files come from the models-1 release (else its mirror), checked by SHA-256; the APK extracts them to nativeLibraryDir,
// the only place Android 10+ lets an app run a program. The emulator ABI gets its own copy.
val qjsJniLibs = tasks.register("qjsJniLibs") {
    // abi → (asset, SHA-256); a plain LinkedHashMap of Pairs keeps the configuration cache happy.
    val pins = LinkedHashMap<String, Pair<String, String>>()
    pins["arm64-v8a"] = "qjs-v0.18.0-linux-aarch64" to "2c005c7171424a598d31c53c8dc4a0ae2e4958eb6fbb37908c885a307c78187c"
    if (emulatorAbi == "x86_64") pins["x86_64"] = "qjs-v0.18.0-linux-x86_64" to "85ded23b9fabe8c1644fc40a8d2bbdd71157affcbd807359c618cc717ee24d7d"
    val out = layout.buildDirectory.dir("generated/qjs-jni")
    inputs.property("pins", pins.toString())
    outputs.dir(out)
    doLast {
        fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
        pins.forEach { (abi, pin) ->
            val f = File(out.get().asFile, "$abi/libqjs.so")
            if (f.isFile && sha(f.readBytes()) == pin.second) return@forEach
            val bytes = listOf("https://github.com/Alalkipgen/Auto-Flow/releases/download/models-1/",
                "https://github.com/Alalkipgen/autoflow-models/releases/download/models-1/").firstNotNullOfOrNull { base ->
                runCatching { URI(base + pin.first).toURL().readBytes() }.getOrNull()?.takeIf { sha(it) == pin.second }
            } ?: throw GradleException("${pin.first}: not downloaded, or not the pinned file")
            f.parentFile.mkdirs()
            f.writeBytes(bytes)
        }
    }
}

android {
    namespace = "io.github.alalkipgen.autoflow"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "io.github.alalkipgen.autoflow"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = ciVersionCode
        versionName = "1.2.0"
        testInstrumentationRunner = "io.github.alalkipgen.autoflow.android.RestoreRegressionInstrumentation"
        buildConfigField("String", "GIT_SHA", "\"$gitSha\"")
        buildConfigField("String", "SIGNING", "\"${if (keystoreFile != null) "stable" else "runner-debug"}\"")
        // The bundled ffmpeg exists for arm64-v8a only.
        ndk { abiFilters += listOfNotNull("arm64-v8a", emulatorAbi) }
    }

    // Extract native libs to nativeLibraryDir, the only place Android 10+ lets the app exec libffmpeg.so.
    packaging {
        jniLibs { useLegacyPackaging = true }
        // The JNA jar's libraries for other systems (≈ 5 MB); Android loads libjnidispatch.so from jniLibs.
        resources { excludes += listOf("com/sun/jna/*/libjnidispatch.*", "com/sun/jna/*/jnidispatch.dll") }
    }

    // CI-generated assets: ffmpeg BUILDINFO + licenses, self-test fixtures. Absent in local builds.
    // A plain File: AGP rejects Provider instances in the SourceSet API.
    sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/bundled").get().asFile)
    // The bundled models.json (same file the desktop app ships as a resource).
    sourceSets.getByName("main").assets.srcDir(rootProject.file("config"))
    // Built-in fonts as assets fonts/*.ttf, decoded before the build (see decodeBuiltInFonts).
    sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/fonts").get().asFile)
    // The third-party notice list (see thirdPartyNotice).
    sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/notices").get().asFile)
    // The voice gate's lines (see voiceBenchLines).
    sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/voice-bench").get().asFile)

    // See sherpaJniLibs.
    sourceSets.getByName("main").jniLibs.srcDir(layout.buildDirectory.dir("generated/sherpa-jni").get().asFile)
    // See qjsJniLibs.
    sourceSets.getByName("main").jniLibs.srcDir(layout.buildDirectory.dir("generated/qjs-jni").get().asFile)

    sourceSets.getByName("androidTest").assets.srcDir(layout.buildDirectory.dir("generated/restore-regression").get().asFile)

    signingConfigs {
        if (keystoreFile != null) {
            create("stable") {
                storeFile = file(keystoreFile)
                storePassword = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").orNull
                keyAlias = providers.environmentVariable("ANDROID_KEY_ALIAS").orNull
                keyPassword = providers.environmentVariable("ANDROID_KEY_PASSWORD").orNull
            }
        }
    }

    buildTypes {
        debug {
            signingConfigs.findByName("stable")?.let { signingConfig = it }
        }
        // The APK CI ships is the release build — not debuggable, signed with the same stable key, so it installs
        // over the debug builds before it. No R8 shrinking (the app was never tested shrunk; Koin, JNA and sherpa-onnx
        // reach classes by name). Without the key (a fork, a local build) it is signed with the debug key and Self-test
        // says "signing runner-debug".
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("stable") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures { buildConfig = true }

    // JVM unit tests of the render queue/worker logic with fakes; Android stubs return defaults.
    testOptions { unitTests.isReturnDefaultValues = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":ai"))
    implementation(project(":media"))
    implementation(project(":platform"))
    implementation(project(":ui"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.koin.android)
    // Self-test fallback when exec of the bundled ffmpeg is blocked on a device.
    implementation(libs.media3.transformer)
    implementation(libs.media3.effect)
    implementation(libs.media3.common)
    // Renders run one at a time in a WorkManager foreground worker.
    implementation(libs.androidx.work.runtime)
    sherpaAar("com.k2fsa.sherpa.onnx:sherpa-onnx:${libs.versions.sherpa.onnx.get()}@aar")
    jnaAar("net.java.dev.jna:jna:${libs.versions.jna.get()}@aar")
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

tasks.named("preBuild") { dependsOn(decodeBuiltInFonts, sherpaJniLibs, qjsJniLibs, thirdPartyNotice, voiceBenchLines) }
