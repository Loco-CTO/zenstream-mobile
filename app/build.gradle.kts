import java.util.Properties

plugins {
    alias(libs.plugins.ksp)
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kover)
}

val versionProperties =
    Properties().apply {
        val versionFile = rootProject.file("version.properties")
        if (versionFile.isFile) {
            versionFile.inputStream().use(::load)
        }
    }

fun configuredValue(name: String): String? = providers.gradleProperty(name).orNull

fun configuredOrEnvironmentValue(propertyName: String, environmentName: String): String? =
    providers
        .gradleProperty(propertyName)
        .orElse(providers.environmentVariable(environmentName))
        .orNull

val semanticVersion =
    configuredValue("zenstreamVersion") ?: versionProperties.getProperty("version") ?: "0.0.1"
val semanticVersionMatch =
    Regex("(\\d+)\\.(\\d+)\\.(\\d+)(-rc\\.[1-9]\\d*)?").matchEntire(semanticVersion)
        ?: error("zenstreamVersion must use X.Y.Z or X.Y.Z-rc.N")
val semanticMinor = semanticVersionMatch.groupValues[2].toLong()
val semanticPatch = semanticVersionMatch.groupValues[3].toLong()

require(semanticMinor in 0..999L && semanticPatch in 0..999L) {
    "zenstreamVersion minor and patch components must be below 1000"
}

val semanticVersionCode =
    semanticVersionMatch.groupValues[1].toLong() * 1_000_000L +
        semanticMinor * 1_000L +
        semanticPatch

require(semanticVersionCode in 1..2_100_000_000L) {
    "zenstreamVersion produces an Android versionCode outside the supported range"
}

val mainVersion =
    configuredValue("zenstreamMain")?.toIntOrNull()?.takeIf { it >= 0 }
        ?: Regex("\\\"main\\\"\\s*:\\s*(\\d+)")
            .find(rootProject.file(".main-version.json").takeIf { it.isFile }?.readText().orEmpty())
            ?.groupValues
            ?.get(1)
            ?.toIntOrNull()
            ?.takeIf { it >= 0 }
        ?: 0
val releaseBuild = configuredValue("zenstreamRelease") == "true"
val displayVersion =
    if (releaseBuild || mainVersion == 0 || semanticVersionMatch.groupValues[4].isNotEmpty()) {
        semanticVersion
    } else {
        "$semanticVersion-main.$mainVersion"
    }

val releaseStoreFile =
    configuredOrEnvironmentValue("releaseStoreFile", "ANDROID_RELEASE_STORE_FILE")
val releaseStorePassword =
    configuredOrEnvironmentValue("releaseStorePassword", "ANDROID_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = configuredOrEnvironmentValue("releaseKeyAlias", "ANDROID_RELEASE_KEY_ALIAS")
val releaseKeyPassword =
    configuredOrEnvironmentValue("releaseKeyPassword", "ANDROID_RELEASE_KEY_PASSWORD")
val hasReleaseSigning =
    listOf(
            releaseStoreFile,
            releaseStorePassword,
            releaseKeyAlias,
            releaseKeyPassword,
        )
        .all { !it.isNullOrBlank() }

val ciDebugStoreFile =
    configuredOrEnvironmentValue("ciDebugStoreFile", "ANDROID_CI_DEBUG_STORE_FILE")
val ciDebugStorePassword =
    configuredOrEnvironmentValue("ciDebugStorePassword", "ANDROID_CI_DEBUG_STORE_PASSWORD")
val ciDebugKeyAlias = configuredOrEnvironmentValue("ciDebugKeyAlias", "ANDROID_CI_DEBUG_KEY_ALIAS")
val ciDebugKeyPassword =
    configuredOrEnvironmentValue("ciDebugKeyPassword", "ANDROID_CI_DEBUG_KEY_PASSWORD")
val hasCiDebugSigning =
    listOf(
            ciDebugStoreFile,
            ciDebugStorePassword,
            ciDebugKeyAlias,
            ciDebugKeyPassword,
        )
        .all { !it.isNullOrBlank() }

if (releaseBuild && !hasReleaseSigning) {
    error("A stable release build requires Android release signing configuration")
}

val collectDeviceCoverage = configuredValue("zenstreamDeviceCoverage") == "true"

if (collectDeviceCoverage) {
    kover {
        // Match the agent used by AGP's connected Android test task.
        useJacoco("0.8.14")
        reports {
            variant("debug") {
                additionalBinaryReports.addAll(
                    layout.buildDirectory.dir("ci-device-coverage").map { directory ->
                        directory.asFileTree.matching { include("**/*.ec", "**/*.exec") }.files
                    }
                )
                xml { xmlFile.set(layout.buildDirectory.file("reports/kover/combined.xml")) }
            }
        }
    }
}

android {
    namespace = "com.zenstream.zenstreammobile"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "com.zenstream.zenstreammobile"
        minSdk = 24
        targetSdk = 37
        versionCode = semanticVersionCode.toInt()
        versionName = displayVersion
        buildConfigField("String", "ZENSTREAM_VERSION", "\"$displayVersion\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    sourceSets.getByName("androidTest").assets.srcDir("$projectDir/schemas")

    if (hasReleaseSigning || hasCiDebugSigning) {
        signingConfigs {
            if (hasCiDebugSigning) {
                create("ciDebug") {
                    storeFile = rootProject.file(requireNotNull(ciDebugStoreFile))
                    storePassword = requireNotNull(ciDebugStorePassword)
                    keyAlias = requireNotNull(ciDebugKeyAlias)
                    keyPassword = requireNotNull(ciDebugKeyPassword)
                }
            }
            if (hasReleaseSigning) {
                create("ciRelease") {
                    storeFile = rootProject.file(requireNotNull(releaseStoreFile))
                    storePassword = requireNotNull(releaseStorePassword)
                    keyAlias = requireNotNull(releaseKeyAlias)
                    keyPassword = requireNotNull(releaseKeyPassword)
                }
            }
        }
    }

    buildTypes {
        debug {
            enableAndroidTestCoverage = collectDeviceCoverage
            // Keep Android Studio debug installs separate from the stable release app.
            applicationIdSuffix = configuredValue("zenstreamApplicationIdSuffix")?.also {
                require(Regex("\\.[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)*").matches(it)) {
                    "zenstreamApplicationIdSuffix must be a dot-prefixed package suffix"
                }
            } ?: ".debug"
            if (hasCiDebugSigning) {
                signingConfig = signingConfigs.getByName("ciDebug")
            }
        }
        release {
            optimization {
                enable = false
            }
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("ciRelease")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
        isCoreLibraryDesugaringEnabled = true
    }
    bundle {
        language {
            enableSplit = false
        }
    }
}

dependencies {
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    androidTestImplementation(libs.androidx.room.testing)
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.lucide.icons.android)
    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.coil.gif)
    implementation(libs.blurhash.android)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.media3.session)
    // Pinned decoder artifacts: dedicated music libFLAC and isolated NextLib audio/video.
    implementation(files("libs/media3-decoder-flac-1.11.1.aar"))
    implementation(files("libs/nextlib-media3ext-1.11.1-0.16.0-zenstream1.aar"))
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    testImplementation(libs.junit)
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.json)
    testImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// Require reproducible dependency resolution for every shipped classpath.
val compatibilityClasspaths = listOf(
    "debugCompileClasspath",
    "debugRuntimeClasspath",
    "releaseCompileClasspath",
    "releaseRuntimeClasspath",
)
configurations.configureEach {
    if (name in compatibilityClasspaths) {
        resolutionStrategy.failOnNonReproducibleResolution()
    }
}

tasks.register("checkDependencyCompatibility") {
    group = "verification"
    inputs.files(compatibilityClasspaths.map { configurations.named(it) })
        .withPropertyName("resolvedClasspaths")
    doLast { logger.lifecycle("Android dependency classpaths resolved successfully") }
}
