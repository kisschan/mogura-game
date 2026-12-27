pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

// The Android Gradle Plugin and its tools (lint, APK signing, bundletool, jetifier, the test platform)
// request these libraries at versions with known advisories (checked 2026-12-22).
// Older plain versions are raised; newer ones, ranges and dynamic versions are left alone.
val toolLibraryFixes = mapOf(
    "org.bouncycastle:bcprov-jdk18on" to "1.87",
    "org.bouncycastle:bcpkix-jdk18on" to "1.87",
    "org.bouncycastle:bcutil-jdk18on" to "1.87",
    "com.google.guava:guava" to "33.7.2-jre",
    "org.bitbucket.b_c:jose4j" to "0.9.7",
    "org.jdom:jdom2" to "2.0.6.1",
    "org.apache.commons:commons-lang3" to "3.20.0",
    "org.apache.httpcomponents:httpclient" to "4.5.14",
) + listOf(
    "buffer", "codec", "codec-http", "codec-http2", "codec-socks", "common", "handler",
    "handler-proxy", "resolver", "transport", "transport-native-unix-common",
).associate { "io.netty:netty-$it" to "4.1.139.Final" } +
    // Older gRPC corrupts data on Netty 4.1.111+ (grpc-java#11284; upstream advises 1.63.2, 1.64.2,
    // 1.65.1 or later), so the test platform's gRPC moves to the version AGP uses for emulator control.
    listOf("api", "context", "core", "netty", "protobuf", "protobuf-lite", "services", "stub", "util")
        .associate { "io.grpc:grpc-$it" to "1.69.1" }

fun releaseNumbers(version: String) = version.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }

fun isOlder(version: String, than: String): Boolean {
    if (version.firstOrNull()?.isDigit() != true || version.any { it in "[](),+" }) return false
    val (a, b) = releaseNumbers(version) to releaseNumbers(than)
    val difference = (0 until maxOf(a.size, b.size)).firstOrNull { a.getOrElse(it) { 0 } != b.getOrElse(it) { 0 } }
    return difference != null && a.getOrElse(difference) { 0 } < b.getOrElse(difference) { 0 }
}

check(isOlder("1.79", "1.87") && isOlder("4.5.6", "4.5.14") && isOlder("2.0.6", "2.0.6.1") &&
    isOlder("32.0.1-jre", "33.7.2-jre") && isOlder("4.1.93.Final", "4.1.139.Final") &&
    isOlder("1.57.2", "1.69.1") && !isOlder("1.87", "1.87") && !isOlder("33.8.0-jre", "33.7.2-jre") &&
    !isOlder("[1.80,)", "1.87") && !isOlder("1.+", "1.87") && !isOlder("latest.release", "1.87") && !isOlder("", "1.87"))

gradle.beforeProject {
    val raiseToolLibrary = Action<DependencyResolveDetails> {
        val fixed = toolLibraryFixes["${requested.group}:${requested.name}"]
        val version = requested.version
        if (fixed != null && version != null && isOlder(version, fixed)) {
            useVersion(fixed)
            because("$version has known advisories")
        }
    }
    buildscript.configurations.configureEach { resolutionStrategy.eachDependency(raiseToolLibrary) }
    configurations.configureEach { resolutionStrategy.eachDependency(raiseToolLibrary) }
}

rootProject.name = "mogura-game"

include(":core")
include(":desktop")
include(":androidApp")
