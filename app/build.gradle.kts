import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val scrcpyVersion = "4.0"
val scrcpyServerSha256 = "84924bd564a1eb6089c872c7521f968058977f91f5ff02514a8c74aff3210f3a"
val scrcpyAssetName = "scrcpy-server"

val timcodeBase = "https://timcode.ru/dl/simple-record"

abstract class FetchVerifiedFile : DefaultTask() {
    /** Tried in order; the first whose bytes match [sha256] wins. */
    @get:Input abstract val urls: ListProperty<String>
    @get:Input abstract val sha256: Property<String>
    @get:Input abstract val fileName: Property<String>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun fetch() {
        val target = outputDir.file(fileName).get().asFile
        val expected = sha256.get().lowercase()
        if (target.exists() && target.sha256() == expected) {
            logger.info("${target.name} is up to date")
            return
        }
        target.parentFile.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.part")
        for (url in urls.get()) {
            logger.lifecycle("Downloading $url")
            // timcode.ru serves two downloads per address at once and answers 503 to a third: wait and retry.
            var ok = false
            for (attempt in 1..BUSY_RETRIES) {
                val connection = URI(url).toURL().openConnection() as java.net.HttpURLConnection
                connection.connectTimeout = TIMEOUT_MS
                connection.readTimeout = TIMEOUT_MS
                val code = runCatching { connection.responseCode }
                if (code.getOrNull() == 503 && attempt < BUSY_RETRIES) {
                    connection.disconnect()
                    Thread.sleep(BUSY_WAIT_MS * attempt)
                    continue
                }
                ok = runCatching {
                    code.getOrThrow().let { if (it != 200) throw IOException("HTTP $it") }
                    connection.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                    tmp.sha256() == expected || throw IOException("SHA-256 mismatch")
                }.getOrElse {
                    logger.warn("$url failed: $it")
                    false
                }
                break
            }
            if (ok) {
                tmp.renameTo(target) || throw GradleException("Cannot move ${tmp.name} to ${target.name}")
                return
            }
            tmp.delete()
        }
        throw GradleException("No source gave ${target.name} with SHA-256 $expected, tried: ${urls.get().joinToString()}")
    }

    private companion object {
        const val BUSY_RETRIES = 4
        const val BUSY_WAIT_MS = 2_000L
        const val TIMEOUT_MS = 30_000
    }

    private fun File.sha256(): String {
        val digest = MessageDigest.getInstance("SHA-256")
        inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

val fetchScrcpyServer = tasks.register<FetchVerifiedFile>("fetchScrcpyServer") {
    urls.set(listOf("https://github.com/Genymobile/scrcpy/releases/download/v$scrcpyVersion/scrcpy-server-v$scrcpyVersion", "$timcodeBase/build/scrcpy-server-v$scrcpyVersion"))
    sha256.set(scrcpyServerSha256)
    fileName.set(scrcpyAssetName)
    outputDir.set(layout.buildDirectory.dir("generated/scrcpy/assets"))
}

val sherpaVersion = "1.13.8"
val sherpaAarName = "sherpa-onnx-$sherpaVersion.aar"

// Published only as a GitHub release asset, not on Maven Central.
val fetchSherpaAar = tasks.register<FetchVerifiedFile>("fetchSherpaAar") {
    urls.set(listOf("https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/$sherpaAarName", "$timcodeBase/build/$sherpaAarName"))
    sha256.set("633c24321e06b1fe79feafa03ea16cbc0f8a286641e2da3559bac91bdb13bd96")
    fileName.set(sherpaAarName)
    outputDir.set(layout.buildDirectory.dir("generated/sherpa"))
}

val fetchSileroVad = tasks.register<FetchVerifiedFile>("fetchSileroVad") {
    urls.set(listOf("https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx", "$timcodeBase/build/silero_vad.onnx"))
    sha256.set("9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6")
    fileName.set("silero_vad.onnx")
    outputDir.set(layout.buildDirectory.dir("generated/vad/assets"))
}

android {
    namespace = "dev.timurt.simplerecord"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.timurt.simplerecord"
        minSdk = 30
        targetSdk = 36
        versionCode = 6
        versionName = "0.4.0"

        buildConfigField("String", "SCRCPY_VERSION", "\"$scrcpyVersion\"")
        buildConfigField("String", "SCRCPY_SERVER_SHA256", "\"$scrcpyServerSha256\"")
        buildConfigField("String", "SCRCPY_ASSET_NAME", "\"$scrcpyAssetName\"")

        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    // The release key stays outside the repo: SR_STORE_FILE and SR_STORE_PASSWORD, or the APK is left unsigned.
    signingConfigs {
        create("release") {
            System.getenv("SR_STORE_FILE")?.let { path ->
                storeFile = file(path)
                storePassword = System.getenv("SR_STORE_PASSWORD")
                keyAlias = "simple-record"
                keyPassword = System.getenv("SR_STORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release").takeIf { it.storeFile != null }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(fetchScrcpyServer, FetchVerifiedFile::outputDir)
        variant.sources.assets?.addGeneratedSourceDirectory(fetchSileroVad, FetchVerifiedFile::outputDir)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.libadb)
    implementation(libs.conscrypt.android)
    implementation(libs.bouncycastle.pkix)
    implementation(files(fetchSherpaAar.map { it.outputDir.file(sherpaAarName) }))
    implementation(libs.commons.compress)
    implementation(libs.androidx.media3.exoplayer)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.org.json)
}
