import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
    }
}
dependencies {
    implementation(project(":shared"))

    implementation(libs.androidx.activity.compose)
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.compose.uiToolingPreview)
    debugImplementation(libs.compose.uiTooling)
}

android {
    namespace = "com.example.universal_memory_application"
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        applicationId = "com.example.universal_memory_application"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "1.0"
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

val verifyReleaseArtifactIsolation by tasks.registering {
    dependsOn("assembleRelease")
    doLast {
        val releaseApks = fileTree(layout.buildDirectory.dir("outputs/apk/release").get().asFile) {
            include("*.apk")
        }.files
        check(releaseApks.size == 1) {
            "Expected exactly one release APK, found ${releaseApks.size}: ${releaseApks.joinToString()}"
        }
        val apk = releaseApks.single()
        val sdk = providers.environmentVariable("ANDROID_HOME").orNull
            ?: providers.environmentVariable("ANDROID_SDK_ROOT").orNull
            ?: error("ANDROID_HOME/ANDROID_SDK_ROOT is required")
        val analyzerCandidates = fileTree("$sdk/cmdline-tools").matching {
            include("*/bin/apkanalyzer")
        }.files
        val analyzer = analyzerCandidates.firstOrNull { candidate ->
            candidate.parentFile?.parentFile?.name == "latest"
        } ?: analyzerCandidates.maxByOrNull { candidate ->
            candidate.parentFile?.parentFile?.name.orEmpty()
        } ?: error("apkanalyzer was not found under $sdk/cmdline-tools")
        check(analyzer.isFile) { "apkanalyzer not found: ${analyzer.absolutePath}" }
        val output = providers.exec {
            commandLine(analyzer.absolutePath, "manifest", "print", apk.absolutePath)
        }.standardOutput.asText.get()
        val forbidden = listOf(
            "PublicationWorkerService",
            "PublicationWorkerBService",
            "PublicationMainProcessWorkerService",
            "PublicationWorkerBase",
            "com.example.universal_memory_application.permission.PUBLICATION_WORKER",
            ":publication_worker_a",
            ":publication_worker_b",
        )
        forbidden.forEach { token ->
            check(!output.contains(token)) { "Release APK manifest contains forbidden debug artifact: $token" }
        }
        listOf("android:allowBackup=\"false\"", "android:dataExtractionRules=").forEach { setting ->
            check(output.contains(setting)) { "Release APK manifest is missing backup protection: $setting" }
        }

        val dexContents = mutableListOf<String>()
        ZipFile(apk).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.name == "classes.dex" || entry.name.matches(Regex("classes[0-9]+\\.dex"))) {
                    dexContents += zip.getInputStream(entry).use { input ->
                        String(input.readBytes(), Charsets.ISO_8859_1)
                    }
                }
            }
        }
        check(dexContents.isNotEmpty()) { "Release APK contains no DEX files" }
        val forbiddenDexTokens = listOf(
            "PublicationWorkerService",
            "PublicationWorkerBService",
            "PublicationMainProcessWorkerService",
            "PublicationWorkerBase",
            "PublicationWorkerProtocol",
            "PublicationWorkerStatus",
            "PublicationArtifactStatus",
            "IPublicationWorker",
            "SqlCipherTestDriver",
            "scr5-worker-test-key",
            "cleanupArtifacts",
        )
        forbiddenDexTokens.forEach { token ->
            check(dexContents.none { it.contains(token) }) {
                "Release APK DEX contains forbidden debug worker artifact: $token"
            }
        }
    }
}

tasks.named("check") { dependsOn(verifyReleaseArtifactIsolation) }
