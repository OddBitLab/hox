import java.io.ByteArrayOutputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.Deflater
import java.util.zip.GZIPOutputStream

plugins {
    id("com.android.application")
    kotlin("android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Hox slim (-PhoxSlim=true): a release build without the bundled Whisper tiny model and with only the English and
// French typing models. The speech model is imported separately (Dictation › Speech model).
val hoxSlim = providers.gradleProperty("hoxSlim").orNull == "true"

// "Fix earlier words" with the small fixer model: -PhoxFixerDir=<folder> packs that folder's three small tables (under
// fixer/) into the assets and ships ONNX Runtime; the two model graphs are downloaded by the app, never packed. Without
// it the APK carries neither.
val hoxFixerDir = providers.gradleProperty("hoxFixerDir").orNull?.takeIf { it.isNotBlank() }?.let { rootProject.file(it) }
    ?.also { require(it.resolve("fixer").isDirectory) { "hoxFixerDir has no fixer/ folder: $it" } }

// Resolved at build time only. A clean install works with airplane mode on.
val modelAssets = layout.buildDirectory.dir("generated/whisper/assets")
val modelRevision = "5359861c739e955e79d9a303bcbc70fb988958b1"
val modelSha256 = "818710568da3ca15689e31a743197b520007872ff9576237bda97bd1b469c3d7"
val prepareSpeechModel by tasks.registering {
    val modelUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/$modelRevision/ggml-tiny-q5_1.bin"
    inputs.property("url", modelUrl)
    inputs.property("sha256", modelSha256)
    val destination = modelAssets.map { it.file("whisper-tiny.bin") }
    outputs.file(destination)
    doLast {
        val file = destination.get().asFile
        file.parentFile.mkdirs()
        val part = Files.createTempFile(file.parentFile.toPath(), "whisper", ".part")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            URI(modelUrl).toURL().openConnection().apply {
                connectTimeout = 30_000
                readTimeout = 120_000
            }.getInputStream().use { stream ->
                DigestInputStream(stream, digest).use { input ->
                    Files.newOutputStream(part).use { output -> input.copyTo(output) }
                }
            }
            check(digest.digest().joinToString("") { "%02x".format(it) } == modelSha256) {
                "Whisper model checksum mismatch"
            }
            Files.move(part, file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(part)
        }
    }
}

// Labs › Dictation sounds plays desktop Hex's own sound sets, read from the repository rather than copied: the
// dictation sounds of each set only (none of the onboarding sounds), as assets/sounds/<set>/<sound>.wav.
val soundAssets = layout.buildDirectory.dir("generated/sounds/assets")
val prepareDictationSounds by tasks.registering(Sync::class) {
    val sets = listOf("classic", "signature", "click", "soft", "wood", "analog", "thock")
    val sounds = listOf("start", "stop", "done", "cancel", "error")
    from(rootProject.file("../resources/audio/sounds")) {
        sets.forEach { set -> sounds.forEach { include("$set/$it.wav") } }
    }
    into(soundAssets.map { it.dir("sounds") })
}

// Keep English and French typing models stored raw for zero-copy APK mapping; compress the other typing languages
// deterministically into assets/typing/*.hgz (not .gz, which AGP's asset merger auto-decompresses) so they stay
// offline without bloating the APK or EN/FR installs.
val extraTypingRawFiles = listOf(
    "de.hextm", "de.valid", "de.capitals",
    "es.hextm", "es.valid", "es.capitals",
    "it.hextm", "it.valid", "it.capitals",
    "nb.hextm", "nb.valid",
    "pt.hextm", "pt.valid", "pt.capitals",
)
val extraTypingAssets = layout.buildDirectory.dir("generated/typing-extra/assets")
val prepareExtraTypingPacks by tasks.registering {
    val sourceDir = file("src/main/assets/typing")
    val outDir = extraTypingAssets.map { it.dir("typing") }
    inputs.files(extraTypingRawFiles.map(sourceDir::resolve))
    outputs.dir(outDir)
    doLast {
        val destination = outDir.get().asFile
        destination.deleteRecursively()
        destination.mkdirs()
        for (name in extraTypingRawFiles) {
            val raw = sourceDir.resolve(name)
            val gzBytes = ByteArrayOutputStream()
            object : GZIPOutputStream(gzBytes) {
                init { def.setLevel(Deflater.BEST_COMPRESSION) }
            }.use { out -> raw.inputStream().use { it.copyTo(out) } }
            val bytes = gzBytes.toByteArray()
            // Zero the gzip mtime header bytes (4..7) so builds stay reproducible.
            if (bytes.size >= 10) for (i in 4..7) bytes[i] = 0
            destination.resolve("$name.hgz").writeBytes(bytes)
        }
    }
}

val fixerAssets = layout.buildDirectory.dir("generated/fixer/assets")
val prepareFixerTables by tasks.registering(Sync::class) {
    hoxFixerDir?.let { from(it) { include("fixer/rules.tsv", "fixer/extra.tsv", "fixer/tokenizer.tsv") } }
    into(fixerAssets)
}

// Resolve the key relative to its private properties file, never to a checked-in path.
val uploadProperties = providers.environmentVariable("HOX_ANDROID_KEYSTORE_PROPERTIES").orNull
    ?.let(::file) ?: File(System.getProperty("user.home"), ".config/hox-android/keystore.properties")
val upload = Properties().apply {
    if (uploadProperties.isFile) uploadProperties.inputStream().use(::load)
}
val requireUploadKey by tasks.registering {
    doLast {
        check(uploadProperties.isFile) {
            "Release packaging requires a keystore.properties file; set HOX_ANDROID_KEYSTORE_PROPERTIES to it."
        }
        check(listOf("storeFile", "storePassword", "keyAlias", "keyPassword").all { !upload.getProperty(it).isNullOrBlank() } &&
            uploadProperties.parentFile.resolve(upload.getProperty("storeFile")).isFile) {
            "Release packaging requires storeFile, storePassword, keyAlias and keyPassword in keystore.properties, with storeFile beside it."
        }
    }
}

// Hex Preview (the `preview` build type) is signed with its own key, never the Play upload key, read the same way.
val previewProperties = providers.environmentVariable("HOX_ANDROID_PREVIEW_KEYSTORE_PROPERTIES").orNull
    ?.let(::file) ?: File(System.getProperty("user.home"), ".config/hox-android-preview/keystore.properties")
val previewKey = Properties().apply {
    if (previewProperties.isFile) previewProperties.inputStream().use(::load)
}
val requirePreviewKey by tasks.registering {
    doLast {
        check(listOf("storeFile", "storePassword", "keyAlias", "keyPassword").all { !previewKey.getProperty(it).isNullOrBlank() } &&
            previewProperties.parentFile.resolve(previewKey.getProperty("storeFile")).isFile) {
            "Hox Preview packaging requires the preview keystore and its keystore.properties."
        }
    }
}
// A Hex Preview build's number: android/scripts/preview-release.sh passes the count of dev's commits up to the
// commit it builds, which only grows. A local build without it is build 1 and updates to any published one.
val previewBuild = providers.gradleProperty("hoxPreviewBuild").orNull?.toInt() ?: 1
// No default channel: a build without -PhoxPreviewChannel=… has its updater disabled and makes no update request.
val previewChannel = providers.gradleProperty("hoxPreviewChannel").orNull?.trim().orEmpty()

android {
    namespace = "com.oddbitlab.hox"
    compileSdk = 36
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.oddbitlab.hox"
        minSdk = 31
        targetSdk = 36
        versionCode = 51
        versionName = "0.3.26"
        // Labs › Diagnostics: Hex Preview and debug builds (below), never the Play release.
        buildConfigField("boolean", "DIAGNOSTICS", "false")
        // The publisher's update feed and Hox's own installer; off only in the private test app (`trial`).
        buildConfigField("boolean", "UPDATES", "true")
        buildConfigField("boolean", "FIXER", (hoxFixerDir != null).toString())
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild.cmake {
            arguments += listOf("-DANDROID_STL=c++_static", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON")
            targets += listOf("hexspeech", "hexenglish", "hexenglish_i8mm")
        }
    }
    externalNativeBuild.cmake {
        path = file("src/main/cpp/CMakeLists.txt")
        version = "3.22.1"
    }
    signingConfigs {
        create("upload") {
            storeFile = upload.getProperty("storeFile")?.let { uploadProperties.parentFile.resolve(it) }
            storePassword = upload.getProperty("storePassword")
            keyAlias = upload.getProperty("keyAlias")
            keyPassword = upload.getProperty("keyPassword")
        }
        create("preview") {
            storeFile = previewKey.getProperty("storeFile")?.let { previewProperties.parentFile.resolve(it) }
            storePassword = previewKey.getProperty("storePassword")
            keyAlias = previewKey.getProperty("keyAlias")
            keyPassword = previewKey.getProperty("keyPassword")
        }
    }
    buildTypes {
        debug { buildConfigField("boolean", "DIAGNOSTICS", "true") }
        release {
            // Hox slim builds are field-test builds: they keep Labs › Diagnostics so clipboard reports can be captured.
            buildConfigField("boolean", "DIAGNOSTICS", if (hoxSlim) "true" else "false")
            isDebuggable = false
            isJniDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("upload")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // Hex Preview: the release build as an APK outside Google Play, beside the Play app, with its own updater
        // (src/preview). Play builds get src/play's empty one: Google Play forbids an app updating itself.
        create("preview") {
            initWith(getByName("release"))
            applicationIdSuffix = ".preview"
            signingConfig = signingConfigs.getByName("preview")
            matchingFallbacks += "release"
            resValue("string", "update_channel", previewChannel)
            buildConfigField("boolean", "DIAGNOSTICS", "true")
        }
        // Hox Test: a private build that installs beside Hox. Debug's key, but not debuggable, so it runs at normal
        // speed. No updater (src/trial).
        create("trial") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".trial"
            versionNameSuffix = "-trial"
            isDebuggable = false
            isJniDebuggable = false
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "debug"
            buildConfigField("boolean", "DIAGNOSTICS", "true")
            buildConfigField("boolean", "UPDATES", "false")
        }
    }
    sourceSets["debug"].java.srcDir("src/play/java")
    sourceSets["release"].java.srcDir("src/play/java")
    packaging.resources.excludes += setOf(
        "DebugProbesKt.bin",
        // Identical Apache 2.0 copies; assets/licenses/apache-2.0.txt is already bundled.
        "META-INF/androidx/**/LICENSE.txt",
    )
    buildFeatures { compose = true; buildConfig = true }
    // Robolectric real-view tests resolve Hex's own colours, strings, vectors and fonts.
    testOptions.unitTests.isIncludeAndroidResources = true
    // The fixer model's own tests run only where its files are.
    hoxFixerDir?.let { dir -> testOptions.unitTests.all { it.systemProperty("hox.fixerDir", dir.absolutePath) } }
    // TypingModel.asset maps each typing file through openFd, which fails on a compressed asset (TypingAssetsTest).
    // Labs › Dictation sounds hands SoundPool each sound through openFd too.
    androidResources {
        noCompress += listOf("bin", "hextm", "valid", "capitals", "spellings", "keep", "wav", "ogg", "hgz", "onnx")
        // Ship only EN/FR raw typing files; the other languages come from prepareExtraTypingPacks as *.hgz.
        // Preserve AGP 8.10.1's exact default pattern (including <dir>_*) alongside the excluded raw files.
        ignoreAssetsPattern = "!.svn:!.git:!.ds_store:!*.scc:.*:<dir>_*:!CVS:!thumbs.db:!picasa.ini:!*~:" +
            extraTypingRawFiles.joinToString(":") { "!$it" }
    }
    if (!hoxSlim) sourceSets["main"].assets.srcDir(modelAssets)
    sourceSets["main"].assets.srcDir(soundAssets)
    sourceSets["main"].assets.srcDir(extraTypingAssets)
    if (hoxFixerDir != null) sourceSets["main"].assets.srcDir(fixerAssets)
    // The same plain-text Android policy ships in Settings and in the Play listing drafts.
    sourceSets["main"].assets.srcDir(rootProject.file("play/policy"))
    // The Hex words file's shared cases, read by path rather than copied (docs/specs/hex-words.md).
    sourceSets["test"].resources.srcDir("../../tests/fixtures/hex-words")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

androidComponents {
    onVariants(selector().withBuildType("preview")) { variant ->
        val name = "${android.defaultConfig.versionName}-preview.$previewBuild"
        variant.outputs.forEach { it.versionCode.set(previewBuild); it.versionName.set(name) }
    }
}

kotlin.compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
tasks.matching { it.name in setOf("packageRelease", "packageReleaseBundle", "signReleaseBundle", "bundleRelease", "assembleRelease") }
    .configureEach { dependsOn(requireUploadKey) }
tasks.matching { it.name in setOf("packagePreview", "assemblePreview") }.configureEach { dependsOn(requirePreviewKey) }
// Unmodified InterVariable.ttf from rsms/inter v4.1, stored locally for offline builds.
val verifyInter by tasks.registering {
    val font = file("src/main/res/font/inter_variable.ttf")
    inputs.file(font)
    doLast {
        check(MessageDigest.getInstance("SHA-256").digest(font.readBytes()).joinToString("") { "%02x".format(it) }
            == "4989b125924991b90d05b2d16e0e388c48f7d5bb8b30539bbf9c755278d0ccaf") { "Inter v4.1 checksum mismatch" }
    }
}
// Pin the licensed typing files — models, word lists, and the curated never-rewrite keep lists — so an
// older prototype word-pair list cannot slip into an APK.
val verifyTypingModels by tasks.registering {
    val dir = file("src/main/assets/typing")
    val names = listOf("en.hextm", "es.hextm", "de.hextm", "nb.hextm", "fr.hextm", "it.hextm", "pt.hextm", "en.valid",
        "es.valid", "de.valid", "nb.valid", "fr.valid", "it.valid", "pt.valid",
        "en.capitals", "es.capitals", "de.capitals", "fr.capitals", "it.capitals", "pt.capitals", "en.spellings",
        "en.keep", "fr.keep", "swipe.bin")
    val manifest = dir.resolve("SHA256SUMS")
    inputs.files(names.map(dir::resolve) + manifest)
    doLast {
        val entries = manifest.readLines().map { it.trim().split(Regex("\\s+")) }.associate { it.last() to it.first() }
        check(entries.keys == names.toSet())
        for (name in names) {
            val actual = MessageDigest.getInstance("SHA-256").digest(dir.resolve(name).readBytes()).joinToString("") { "%02x".format(it) }
            check(entries[name] == actual) { "Unverified typing model: $name" }
        }
    }
}
// Type's graphs are a download: one that got into an APK's assets, from any folder, stops the build.
tasks.matching { it.name.matches(Regex("merge(Debug|Release|Preview|Trial)Assets")) }.configureEach {
    doLast {
        val graphs = outputs.files.asFileTree.matching { include("**/*.onnx") }.files
        check(graphs.isEmpty()) { "A model graph is packed in the assets: ${graphs.joinToString { it.name }}" }
    }
}
tasks.named("preBuild").configure {
    dependsOn(prepareDictationSounds, prepareExtraTypingPacks, verifyInter, verifyTypingModels)
    if (hoxFixerDir != null) dependsOn(prepareFixerTables)
    if (!hoxSlim) dependsOn(prepareSpeechModel)
}
// Every native library the APK ships, Hex's own and AndroidX's prebuilt ones, gets the check Hex's get when they are built
// (src/main/cpp/check-imports.cmake): no call that starts, replaces or traces a process or loads a shared object, and
// nothing exported but JNI entry points.
tasks.matching { it.name.matches(Regex("merge(Debug|Release|Preview|Trial)NativeLibs")) }.configureEach {
    val script = file("src/main/cpp/check-imports.cmake")
    val cmake = android.sdkDirectory.resolve("cmake/3.22.1/bin/cmake")
    val nm = android.ndkDirectory.resolve("toolchains/llvm/prebuilt").listFiles().orEmpty().map { it.resolve("bin/llvm-nm") }
    doLast {
        val tool = nm.first { it.canExecute() }
        // ONNX Runtime calls dlopen and prctl and exports a C API, so it does not meet this rule. Only a debug, trial or
        // release build with the fixer model may carry it, and there it must still start no process and carry no telemetry.
        // Preview builds stop here until that is decided on purpose.
        val fixerBuild = hoxFixerDir != null &&
            name in setOf("mergeDebugNativeLibs", "mergeTrialNativeLibs", "mergeReleaseNativeLibs")
        val libraries = outputs.files.asFileTree.matching { include("**/*.so") }.files
        check(libraries.isNotEmpty()) { "No native libraries to check" }
        for (library in libraries) {
            val runtime = fixerBuild && library.name in setOf("libonnxruntime.so", "libonnxruntime4j_jni.so")
            val process = ProcessBuilder(cmake.path, "-DNM=${tool.path}", "-DLIB=${library.path}", "-DRUNTIME=$runtime",
                "-P", script.path)
                .redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            check(process.waitFor() == 0) { output.trim() }
        }
    }
}

// Unit tests run the desktop ONNX Runtime; the Android one carries the same Java classes.
configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
    exclude(group = "com.microsoft.onnxruntime", module = "onnxruntime-android")
}

configurations.all {
    // The offline build cache has guava's coroutines bridge only at 1.9.0; emoji2 works with that line.
    resolutionStrategy.force("org.jetbrains.kotlinx:kotlinx-coroutines-guava:1.9.0")
}

dependencies {
    implementation("androidx.core:core:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    // The style bundle Android's password managers require to render inline suggestions in the strip.
    implementation("androidx.autofill:autofill:1.1.0")
    implementation(platform("androidx.compose:compose-bom:2025.05.01"))
    implementation("androidx.compose.material3:material3")
    // The keyboard's emoji panel (Apache 2.0): categories, recents and skin tones, all kept on the device.
    implementation("androidx.emoji2:emoji2-emojipicker:1.7.0")
    // Not a newer one without looking: 1.30 to 1.32 start Microsoft's 1DS telemetry with the app (a content provider).
    // check-imports.cmake stops a build that carries it.
    val onnxRuntime = "com.microsoft.onnxruntime:onnxruntime-android:1.23.2"
    if (hoxFixerDir != null) implementation(onnxRuntime) else compileOnly(onnxRuntime)
    testImplementation("com.microsoft.onnxruntime:onnxruntime:1.23.2")
    testImplementation("junit:junit:4.13.2")
    // Real-view screenshot tests render the keyboard's own Views with Robolectric native graphics.
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation(platform("androidx.compose:compose-bom:2025.05.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    // Robolectric's offline dependency cache carries the newer test core/coroutines artifacts; pin them explicitly.
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
}
