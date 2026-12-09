// Plugins are declared once here and applied per module. Versions: gradle/libs.versions.toml.
plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
}

// Every test task runs in its module folder (evidence paths such as `build/reports/...` are relative to it) and makes
// its temp folders under `build/test-tmp/<task>`, emptied before each run and removed by `clean`, so no test leaves
// folders in the system temp directory. `autoflow.repoRoot` names the repository for tests that scan its sources.
subprojects {
    tasks.withType<Test>().configureEach {
        val tmp = layout.buildDirectory.dir("test-tmp/$name").get().asFile
        workingDir = projectDir
        systemProperty("java.io.tmpdir", tmp.absolutePath)
        systemProperty("autoflow.repoRoot", rootDir.absolutePath)
        doFirst { tmp.deleteRecursively(); tmp.mkdirs() }
    }
}
