rootProject.name = "auto-flow"

pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        // Sherpa-onnx is not on Maven Central; its jars and AAR come from its GitHub release, this group only,
        // each file pinned by SHA-256 in gradle/verification-metadata.xml.
        exclusiveContent {
            forRepository {
                ivy {
                    name = "sherpaOnnxReleases"
                    url = uri("https://github.com/k2-fsa/sherpa-onnx/releases/download")
                    patternLayout {
                        artifact("v[revision]/[artifact]-[revision].[ext]")
                        // The release's library archives (`sherpa-onnx-v2.0.1-<os>-…-lib.tar.bz2`), as classifiers.
                        artifact("v[revision]/[artifact]-v[revision]-[classifier].[ext]")
                    }
                    metadataSources { artifact() }
                }
            }
            filter { includeGroup("com.k2fsa.sherpa.onnx") }
        }
        // YFT's site readers (link import): plain jars on YFT's `lib-N` prereleases, this group only, each file pinned
        // by SHA-256 in gradle/verification-metadata.xml.
        exclusiveContent {
            forRepository {
                ivy {
                    name = "yftLibs"
                    url = uri("https://github.com/Alalkipgen/YFT/releases/download")
                    patternLayout { artifact("lib-[revision]/yft-[artifact]-[revision](-[classifier]).[ext]") }
                    metadataSources { artifact() }
                }
            }
            filter { includeGroup("io.github.alalkipgen.yft") }
        }
    }
}

include(":core", ":ai", ":media", ":platform", ":ui", ":app-desktop", ":app-android")
