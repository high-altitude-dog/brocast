import java.util.Properties
import groovy.json.JsonSlurper

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "org.beachsync.proto"
    compileSdk = 36   // bare-kit-kotlin needs it

    defaultConfig {
        // The id is due to change (R10). -PappId=… builds under another one, which offers to take over from -PmoveFrom=… on its first start (docs/moving.md).
        applicationId = (findProperty("appId") as String?) ?: "org.beachsync.proto"
        val moveFrom = (findProperty("moveFrom") as String?) ?: "org.beachsync.proto"
        manifestPlaceholders["moveFrom"] = moveFrom
        buildConfigField("String", "MOVE_FROM", "\"$moveFrom\"")
        minSdk = 31          // Android 12: full-tracking GNSS requests without fallbacks
        targetSdk = 36       // Play wants it for new apps; passed on two phones, 26 Dec 2026
        // Goes up with every release (version.properties, tools/sign-release.sh): without that, an old APK installs over a newer one.
        val version = Properties().apply { rootProject.file("version.properties").inputStream().use { load(it) } }
        versionCode = version.getProperty("code").trim().toInt()
        versionName = version.getProperty("name").trim()
        ndk { abiFilters += "arm64-v8a" }   // the engine's native add-ons are built for arm64 only; every test phone is arm64
        // An APK for anybody to download is built with -Ppublic: it leaves out what local.properties holds, as anyone can read it out of an APK.
        // tools/release-scan.py checks the result before it's published.
        // The default station news feed (hand-off 47). The BBC URL carries a key, so it comes from local.properties (gitignored), never this file.
        val local = Properties().apply { rootProject.file("local.properties").takeIf { it.exists() && !hasProperty("public") }?.inputStream()?.use { load(it) } }
        buildConfigField("String", "NEWS_BBC_URL", "\"" + (local.getProperty("news.bbc.url") ?: "") + "\"")
        // The web player's address for Share (hand-off 74), e.g. https://<host>/ ; from local.properties like the news feed, so the host stays out of git.
        // -Pplay builds the Google Play edition: fewer permissions (src/play/AndroidManifest.xml), and what needs them is hidden.
        buildConfigField("boolean", "PLAY", "${hasProperty("play")}")
        // -Pdht=host:port: a test build that knows only a private test network (docs/phone-station.md). Never in one that others get.
        buildConfigField("String", "DHT", "\"" + (if (hasProperty("public")) "" else findProperty("dht") ?: "") + "\"")
        buildConfigField("String", "WEB_PLAYER_URL", "\"" + (local.getProperty("web.player.url") ?: "") + "\"")
    }

    // The Pears engine's native add-ons and the C++ runtime they need, made by the tasks below.
    sourceSets["main"].jniLibs.srcDirs("src/main/addons", "src/main/libcxx")
    // Packed native code: the APK is 32 MB, not 86 (with shrinking), which counts for a download or for the app sent phone to phone. Installed, it takes a little more room.
    packaging { jniLibs { useLegacyPackaging = true } }

    // Release key for public APKs. It lives outside the repo; its path and password come from ~/.gradle/gradle.properties
    // (brocastReleaseStore, brocastReleaseAlias, brocastReleasePassword). Without them a release build stops, unless it's asked for unsigned with
    // -PunsignedRelease, to be signed by hand with tools/sign-release.sh. It's never signed with the debug key: such an APK looks like a release and isn't.
    val releaseStore = (findProperty("brocastReleaseStore") as String?)?.let { file(it) }?.takeIf { it.exists() }
    val unsignedRelease = hasProperty("unsignedRelease")
    val noKey = releaseStore == null && !unsignedRelease
    tasks.matching { it.name == "packageRelease" || it.name == "packageReleaseBundle" }.configureEach {
        doFirst { if (noKey) throw GradleException("No release key: set brocastReleaseStore, brocastReleaseAlias and brocastReleasePassword, or build with -PunsignedRelease and sign with tools/sign-release.sh") }
    }
    signingConfigs {
        if (releaseStore != null) create("release") {
            storeFile = releaseStore
            storePassword = findProperty("brocastReleasePassword") as String
            keyAlias = findProperty("brocastReleaseAlias") as String
            keyPassword = findProperty("brocastReleasePassword") as String
        }
    }

    buildTypes {
        release {
            // Takes unused code out, renames and rewrites nothing (shrink.pro). -PnoShrink builds without, to see if a fault comes from it.
            isMinifyEnabled = !hasProperty("noShrink")
            proguardFiles(getDefaultProguardFile("proguard-android.txt"), "shrink.pro")
            isShrinkResources = false
            signingConfig = if (unsignedRelease) null else signingConfigs.findByName("release")
        }
    }

    if (hasProperty("play")) sourceSets["release"].manifest.srcFile("src/play/AndroidManifest.xml")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    // Something this Android version has and an older one lacks stops the release build, not a phone (26 Dec 2026).
    lint { fatal += "NewApi" }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

/*
 * The Pears engine (pears/engine) in a bare-kit worklet: pears/host/worklet.js packed into one bundle, its native add-ons
 * linked for arm64, before every build. Needs `npm install` in pears/ once. As in pears/android-test (step 1).
 */
val pears = rootDir.parentFile.resolve("pears")
val appDir = projectDir
val packEngine by tasks.registering(Exec::class) {
    workingDir = pears
    commandLine("nice", "node_modules/.bin/bare-pack", "--preset", "android", "--out", appDir.resolve("src/main/assets/engine.bundle").path, "host/worklet.js")
}
val linkAddons by tasks.registering(Exec::class) {
    workingDir = pears
    commandLine("nice", "node_modules/.bin/bare-link", "--host", "android-arm64", "--out", appDir.resolve("src/main/addons").path, "host/worklet.js")
}
// udx-native needs the NDK's C++ runtime, which bare-kit doesn't ship: one 1.8 MB file from NDK r27c, fetched by range request.
val fetchLibcxx by tasks.registering(Exec::class) {
    val out = file("src/main/libcxx/arm64-v8a/libc++_shared.so")
    onlyIf { !out.exists() }
    doFirst { out.parentFile.mkdirs() }
    commandLine("python3", "-I", rootDir.resolve("fetch_from_zip.py").path, "https://dl.google.com/android/repository/android-ndk-r27c-linux.zip",
        "sysroot/usr/lib/aarch64-linux-android/libc++_shared.so", out.path)
}
tasks.named("preBuild") { dependsOn(packEngine, linkAddons, fetchLibcxx) }

dependencies {
    testImplementation("junit:junit:4.13.2")
    // The engine host. Not used by the timing code.
    implementation("com.github.holepunchto.bare-kit-kotlin:bare-kit-kotlin-android:v0.2.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    // Compose is for screens only: the timing code must not depend on it.
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.9.3")
    // A dependency pulls in Fragment 1.0.0, which breaks registerForActivityResult; 1.8 is the current one.
    implementation("androidx.fragment:fragment:1.8.5")
    // Pass it on (hand-off 53): drawing the QR code (ZXing, plain Java) and scanning one (CameraX + ZXing in QrScan.kt: no Google Play, 23 Nov rule). Screens only.
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.camera:camera-camera2:1.4.1")
    implementation("androidx.camera:camera-lifecycle:1.4.1")
    implementation("androidx.camera:camera-view:1.4.1")
}

/*
 * design/tokens.json is the single source for the look, so the app's theme is generated from it on every build
 * and values are never copied by hand. Claude Desktop owns that file; a hand-off that changes it changes the app.
 */
val tokensJson = rootProject.file("../design/tokens.json")
val generatedTokens = layout.buildDirectory.dir("generated/tokens/kotlin")

val generateTokens = tasks.register("generateTokens") {
    inputs.file(tokensJson)
    outputs.dir(generatedTokens)
    doLast {
        @Suppress("UNCHECKED_CAST")
        val root = JsonSlurper().parse(tokensJson) as Map<String, Any?>

        fun camel(path: List<String>) = path.first() + path.drop(1).joinToString("") { it.replaceFirstChar(Char::uppercase) }

        fun argb(v: String): String? {
            val hex = Regex("^#([0-9A-Fa-f]{6})$").find(v)
            if (hex != null) return "0xFF${hex.groupValues[1].uppercase()}"
            val rgba = Regex("""^rgba\((\d+),\s*(\d+),\s*(\d+),\s*([\d.]+)\)$""").find(v) ?: return null
            val (r, g, b, a) = rgba.destructured
            return "0x%02X%02X%02X%02X".format(Math.round(a.toDouble() * 255), r.toInt(), g.toInt(), b.toInt())
        }

        @Suppress("UNCHECKED_CAST")
        val color = root.getValue("color") as Map<String, Any?>
        // A value can name a top-level colour instead of giving one, such as "accent".
        fun resolve(v: String): String? = argb(v) ?: (color[v] as? String)?.let { argb(it) }

        val colors = StringBuilder()
        val marks = StringBuilder()
        fun walkColors(path: List<String>, node: Map<String, Any?>) {
            for ((k, v) in node) {
                val p = path + k
                when (v) {
                    is String -> {
                        if (k == "mark") marks.append("        const val ${camel(path)} = \"${v.substringBefore(' ')}\"\n")
                        else if (k == "color" && path.isNotEmpty()) resolve(v)?.let { colors.append("        const val ${camel(path)} = ${it}L\n") }
                        else resolve(v)?.let { colors.append("        const val ${camel(p)} = ${it}L\n") }
                    }
                    is Map<*, *> -> @Suppress("UNCHECKED_CAST") walkColors(p, v as Map<String, Any?>)
                    else -> {}
                }
            }
        }
        walkColors(emptyList(), color)

        fun numbers(path: List<String>, node: Map<String, Any?>, out: StringBuilder) {
            for ((k, v) in node) {
                when (v) {
                    is Number -> out.append("        const val ${camel(path + k)} = ${v.toDouble()}f\n")
                    is Map<*, *> -> @Suppress("UNCHECKED_CAST") numbers(path + k, v as Map<String, Any?>, out)
                    else -> {}
                }
            }
        }

        fun section(key: String): String {
            val out = StringBuilder()
            @Suppress("UNCHECKED_CAST")
            numbers(emptyList(), root.getValue(key) as Map<String, Any?>, out)
            return out.toString()
        }

        val text = StringBuilder()
        @Suppress("UNCHECKED_CAST")
        for ((name, raw) in root.getValue("type") as Map<String, Map<String, Any?>>) {
            val numeric = raw["font"] == "numeric"
            val tracking = (raw["tracking"] as? String)?.removeSuffix("em")?.toDouble() ?: 0.0
            val tint = (raw["color"] as? String)?.let { resolve(it) }?.let { "${it}L" } ?: "null"
            text.append(
                "        val $name = TextToken(numeric = $numeric, size = ${(raw["size"] as Number).toDouble()}f, " +
                    "weight = ${(raw["weight"] as? Number)?.toInt() ?: 400}, trackingEm = ${tracking}f, color = $tint)\n",
            )
        }

        // The new look (hand-off 99): its own type, sizes and colours, so the screens as they were keep theirs. A style's other numbers (long, min, line) stand
        // beside it as figureLong and so on; a pair is up-and-down, then across. "accent" isn't written: it's the station's colour, known only while running.
        @Suppress("UNCHECKED_CAST")
        val look = root.getValue("look") as Map<String, Any?>
        val lookText = StringBuilder()
        @Suppress("UNCHECKED_CAST")
        for ((name, raw) in look.getValue("type") as Map<String, Map<String, Any?>>) {
            val tracking = (raw["tracking"] as? String)?.removeSuffix("em")?.toDouble() ?: 0.0
            val tint = (raw["color"] as? String)?.let { resolve(it) }?.let { "${it}L" } ?: "null"
            lookText.append("        val $name = TextToken(numeric = ${raw["font"] == "numeric"}, size = ${(raw["size"] as Number).toDouble()}f, weight = ${(raw["weight"] as? Number)?.toInt() ?: 400}, trackingEm = ${tracking}f, color = $tint)\n")
            for ((k, v) in raw) if (v is Number && k != "size" && k != "weight") lookText.append("        const val ${camel(listOf(name, k))} = ${v.toDouble()}f\n")
        }
        val lookSize = StringBuilder()
        @Suppress("UNCHECKED_CAST")
        numbers(emptyList(), look.getValue("size") as Map<String, Any?>, lookSize)
        @Suppress("UNCHECKED_CAST")
        for ((k, v) in look.getValue("size") as Map<String, Any?>) if (v is List<*> && v.size == 2) lookSize.append("        const val ${k}V = ${(v[0] as Number).toDouble()}f\n        const val ${k}H = ${(v[1] as Number).toDouble()}f\n")
        val lookMotion = StringBuilder()
        @Suppress("UNCHECKED_CAST")
        numbers(emptyList(), look.getValue("motion") as Map<String, Any?>, lookMotion)
        val lookColors = StringBuilder()
        fun walkLook(path: List<String>, node: Map<String, Any?>) {
            for ((k, v) in node) {
                if (v is String) argb(v)?.let { lookColors.append("        const val ${camel(path + k)} = ${it}L\n") }
                else if (v is Map<*, *>) @Suppress("UNCHECKED_CAST") walkLook(path + k, v as Map<String, Any?>)
            }
        }
        @Suppress("UNCHECKED_CAST")
        walkLook(emptyList(), look.getValue("color") as Map<String, Any?>)

        val file = generatedTokens.get().file("org/beachsync/proto/ui/Tokens.kt").asFile
        file.parentFile.mkdirs()
        file.writeText(
            """
            |// Generated from design/tokens.json by the generateTokens task. Do not edit.
            |package org.beachsync.proto.ui
            |
            |object Tokens {
            |    object Colors {
            |$colors    }
            |    object Marks {
            |$marks    }
            |    object Text {
            |$text    }
            |    object Radius {
            |${section("radius")}    }
            |    object Space {
            |${section("space")}    }
            |    object Stroke {
            |${section("stroke")}    }
            |}
            |
            |/** The new look (hand-off 99), for the screens in ui/look/. */
            |object LookTokens {
            |    object Text {
            |$lookText    }
            |    object Size {
            |$lookSize    }
            |    object Motion {
            |$lookMotion    }
            |    object Colors {
            |$lookColors    }
            |}
            |
            """.trimMargin(),
        )
    }
}

android.sourceSets["main"].java.srcDir(generatedTokens)
// The satellite table (hand-off 44: IGS metadata, credit in About) ships from design/data as an asset, never copied by hand.
val gnssAssets = layout.buildDirectory.dir("generated/gnss")
val copyGnssTable = tasks.register<Copy>("copyGnssTable") {
    from(rootProject.file("../design/data/gnss_table.json"))
    into(gnssAssets)
}
android.sourceSets["main"].assets.srcDir(gnssAssets)

tasks.named("preBuild") { dependsOn(generateTokens, copyGnssTable) }

// The visualiser (../../visualiser): the page for the Visualiser screen, in every build (user, 19 Nov: the critical path needs it in
// the GitHub release). A debug build skips it when the visualiser folder isn't next to this repo; a release build refuses to.
val visualiserLooks = rootDir.resolve("../../visualiser/looks").normalize()
// Only the visualiser's COMMITTED page (git HEAD of that repo) goes in, never its working tree (user, 2 Dec: half-finished, uncommitted
// work shipped to phones and left the visualiser black). The other session commits when its page is ready; this build follows.
val visualiserRepo = visualiserLooks.parentFile
val copyVisualiser by tasks.registering {
    onlyIf { visualiserLooks.isDirectory }
    val out = layout.buildDirectory.dir("visualiser/assets/visualiser").get().asFile
    outputs.dir(out)
    outputs.upToDateWhen { false }   // cheap, and HEAD can move without any file here changing
    doLast {
        out.deleteRecursively(); out.mkdirs()
        val archive = ProcessBuilder("git", "-C", visualiserRepo.path, "archive", "--format=tar", "HEAD", "looks").redirectError(ProcessBuilder.Redirect.INHERIT).start()
        val untar = ProcessBuilder("tar", "-x", "-C", out.path).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        archive.inputStream.use { i -> untar.outputStream.use { o -> i.copyTo(o) } }
        check(archive.waitFor() == 0 && untar.waitFor() == 0) { "could not take the visualiser page from git HEAD of $visualiserRepo" }
        val head = ProcessBuilder("git", "-C", visualiserRepo.path, "rev-parse", "--short", "HEAD").start().inputStream.bufferedReader().readText().trim()
        logger.lifecycle("visualiser page from commit $head")
    }
}
android.sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("visualiser/assets"))
// The nym word lists and the recovery words (../pears/engine), copied in as assets so the app names stations and checks typed words the way the engine does.
val nymWords = listOf("nym-words.json", "recovery-words.json").map { rootDir.resolve("../pears/engine/$it").normalize() }
val copyNymWords by tasks.registering(Sync::class) {
    from(nymWords)
    into(layout.buildDirectory.dir("nymwords/assets"))
}
android.sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("nymwords/assets"))
tasks.named("preBuild") { dependsOn(copyVisualiser, copyNymWords) }   // before every task that reads assets, lint included
tasks.matching { it.name == "mergeReleaseAssets" }.configureEach {
    doFirst { check(layout.buildDirectory.file("visualiser/assets/visualiser/looks/index.html").get().asFile.isFile) { "release build needs the visualiser page (git HEAD of $visualiserRepo)" } }
}
