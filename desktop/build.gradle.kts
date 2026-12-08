import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.compose")
}

val appVersion = providers.gradleProperty("app.version").get()

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
        optIn.addAll("androidx.compose.material3.ExperimentalMaterial3Api", "androidx.compose.foundation.layout.ExperimentalLayoutApi")
    }
    sourceSets["main"].kotlin.srcDirs("src/main/kotlin", "../common/src", "../common/jvm")
}

sourceSets["main"].resources.srcDir("../common/fonts")
sourceSets["main"].resources.srcDir("../common/sabr")
sourceSets["main"].resources.exclude("lite/**")
sourceSets["main"].resources.srcDir("../common/ejs")

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.github.dokar3:quickjs-kt:1.0.5")
    implementation("io.coil-kt.coil3:coil-compose:3.2.0")
    implementation("com.squareup.okio:okio:3.10.2")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.2.0")
    implementation("net.java.dev.jna:jna:5.17.0")
}

compose.desktop {
    application {
        mainClass = "app.tubehaus.desktop.MainKt"
        jvmArgs += listOf("-Xmx512m")
        nativeDistributions {
            val os = System.getProperty("os.name")
            when {
                os.startsWith("Windows") -> targetFormats(TargetFormat.Msi, TargetFormat.Exe)
                os.startsWith("Mac") -> targetFormats(TargetFormat.Dmg)
                else -> targetFormats(TargetFormat.Deb, TargetFormat.Rpm, TargetFormat.AppImage)
            }
            packageName = "TubeHaus"
            packageVersion = appVersion
            description = "YouTube on your own terms"
            vendor = "TubeHaus"
            copyright = "GPL-3.0"
            appResourcesRootDir.set(project.layout.projectDirectory.dir("resources"))
            modules("java.net.http", "jdk.unsupported", "jdk.httpserver")
            windows {
                menuGroup = "TubeHaus"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "6f1d1c8e-3c43-4a8e-9a55-1b6a8f2a7c11"
                iconFile.set(project.layout.projectDirectory.file("icon.ico"))
            }
            macOS {
                bundleID = "io.github.biolend83.tubehaus"
                appCategory = "public.app-category.video"
                packageVersion = "1." + appVersion.substringAfter('.')
                project.layout.projectDirectory.file("icon.icns").asFile.takeIf { it.exists() }?.let { iconFile.set(it) }
            }
            linux {
                packageName = "tubehaus"
                debMaintainer = "biolend83 <258010694+biolend83@users.noreply.github.com>"
                menuGroup = "AudioVideo"
                appCategory = "Video"
                rpmLicenseType = "GPL-3.0-only"
                shortcut = true
                iconFile.set(project.layout.projectDirectory.file("src/main/resources/icon.png"))
            }
        }
        buildTypes.release.proguard { isEnabled.set(false) }
    }
}

val nowPlayingLib = tasks.register<Exec>("nowPlayingLib") {
    val src = layout.projectDirectory.file("nowplaying/NowPlaying.swift")
    val out = layout.buildDirectory.dir("generated/nowplaying")
    val arch = if (System.getProperty("os.arch") == "aarch64") "arm64" else "x86_64"
    inputs.file(src)
    outputs.dir(out)
    onlyIf { System.getProperty("os.name").startsWith("Mac") && File("/usr/bin/swiftc").exists() }
    doFirst { out.get().dir("nowplaying").asFile.mkdirs() }
    commandLine("/usr/bin/swiftc", "-O", "-emit-library", "-target", "$arch-apple-macos12", src.asFile.path,
        "-o", out.get().file("nowplaying/libnowplaying.dylib").asFile.path)
}
sourceSets["main"].resources.srcDir(nowPlayingLib)

val translateHelper = tasks.register<Exec>("translateHelper") {
    val src = layout.projectDirectory.file("translate/Translate.swift")
    val out = layout.buildDirectory.dir("generated/translate")
    val arch = if (System.getProperty("os.arch") == "aarch64") "arm64" else "x86_64"
    inputs.file(src)
    outputs.dir(out)
    onlyIf { System.getProperty("os.name").startsWith("Mac") && File("/usr/bin/xcrun").exists() }
    File("/Applications").listFiles { f -> f.name.matches(Regex("Xcode_2[6-9][0-9.]*\\.app")) }
        ?.maxByOrNull { it.name }?.let { environment("DEVELOPER_DIR", "${it.path}/Contents/Developer") }
    doFirst { out.get().dir("translate").asFile.mkdirs() }
    commandLine("/usr/bin/xcrun", "swiftc", "-O", "-target", "$arch-apple-macos26", src.asFile.path, "-o", out.get().file("translate/translate-mac").asFile.path)
    isIgnoreExitValue = true
    doLast {
        if (executionResult.get().exitValue != 0) {
            out.get().file("translate/translate-mac").asFile.delete()
            logger.warn("translateHelper: no macOS 26 SDK here, the Mac app is built without comment translation")
        }
    }
}
sourceSets["main"].resources.srcDir(translateHelper)

tasks.register<JavaExec>("engineCheck") {
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.tubehaus.desktop.EngineCheckKt")
}

tasks.register<JavaExec>("engineRepair") {
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.tubehaus.desktop.EngineRepairKt")
}
