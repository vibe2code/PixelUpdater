/*
 * SPDX-FileCopyrightText: 2023 Pixel Updater contributors
 * SPDX-FileCopyrightText: 2022-2023 Andrew Gunnerson
 * SPDX-License-Identifier: Modified by Pixel Updater contributors
 * SPDX-License-Identifier: GPL-3.0-only
 * Based on BCR code.
 */

import com.google.protobuf.gradle.proto
import org.eclipse.jgit.api.ArchiveCommand
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.archive.TarFormat
import org.eclipse.jgit.lib.ObjectId
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.parcelize)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.protobuf)
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(17))
    }
}

buildscript {
    dependencies {
        "classpath"(libs.jgit)
        "classpath"(libs.jgit.archive)
        "classpath"(libs.json)
    }
}

typealias VersionTriple = Triple<String?, Int, ObjectId>

fun describeVersion(git: Git): VersionTriple {
    // jgit doesn't provide a nice way to get strongly-typed objects from its `describe` command
    val describeStr = git.describe().setLong(true).call()

    return if (describeStr != null) {
        val pieces = describeStr.split('-').toMutableList()
        val commit = git.repository.resolve(pieces.removeLast().substring(1))
        val count = pieces.removeLast().toInt()
        val tag = pieces.joinToString("-")

        Triple(tag, count, commit)
    } else {
        val log = git.log().call().iterator()
        val head = log.next()
        var count = 1

        while (log.hasNext()) {
            log.next()
            ++count
        }

        Triple(null, count, head.id)
    }
}

fun getVersionCode(triple: VersionTriple): Int {
    val tag = triple.first
    val (major, minor, build) = if (tag != null) {
        if (!tag.startsWith('v')) {
            throw IllegalArgumentException("Tag does not begin with 'v': $tag")
        }

        val pieces = tag.substring(1).split('.')
        if (pieces.size < 2 || pieces.size > 3) {
            throw IllegalArgumentException("Tag is not in the form 'v<major>.<minor>[.<build>]': $tag")
        }

        // If we have 3 parts, use the build number, otherwise default to 0
        val buildNumber = if (pieces.size == 3) pieces[2].toInt() else 0
        Triple(pieces[0].toInt(), pieces[1].toInt(), buildNumber)
    } else {
        Triple(0, 0, 0)
    }

    // 8 bits for major version, 8 bits for minor version, 8 bits for build, and 8 bits for git commit count
    // We need to ensure each component fits within 8 bits (0-255)
    assert(major in 0 until 1.shl(8))
    assert(minor in 0 until 1.shl(8))
    assert(build in 0 until 1.shl(8))
    assert(triple.second in 0 until 1.shl(8)) // commit count

    // Combine all components into a single integer
    // Use different bit allocation: major(8) | minor(8) | build(8) | commit count(8)
    return major.shl(24) or minor.shl(16) or build.shl(8) or (triple.second and 0xFF)
}

fun getVersionName(git: Git, triple: VersionTriple): String {
    val tag = triple.first ?: "NONE"

    return buildString {
        append(tag)

        if (triple.second > 0) {
            append(".r")
            append(triple.second)

            append(".g")
            git.repository.newObjectReader().use {
                append(it.abbreviate(triple.third).name())
            }
        }
    }
}

fun getSelectedDevice(): String {
    val adbExecutable = androidComponents.sdkComponents.adb.get().asFile

    // Retrieve the target device serial number from the command line
    val targetDeviceSerialFromCommandLine = project.findProperty("s") as String?

    // Retrieve the target device serial number from the environment variable
    val targetDeviceSerialFromEnv = System.getenv("s")

    // Determine the selected device based on priority
    val selectedDevice = targetDeviceSerialFromCommandLine ?: targetDeviceSerialFromEnv
        ?: run {
            // If no target device is specified, determine the selected device
            // by listing available devices and selecting the first one
            val commandDevices = "${adbExecutable.absolutePath} devices"
            val processDevices = Runtime.getRuntime().exec(commandDevices)
            processDevices.waitFor()
            val readerDevices = BufferedReader(InputStreamReader(processDevices.inputStream))
            val devices = readerDevices.lines()
                .filter { it.endsWith("device") }
                .map { it.split('\t')[0] }
                .toList()
            devices.firstOrNull() ?: ""
        }

    return selectedDevice
}

val git = Git.open(File(rootDir, ".git"))!!
val gitVersionTriple = describeVersion(git)
val gitVersionCode = getVersionCode(gitVersionTriple)
val gitVersionName = getVersionName(git, gitVersionTriple)
val gitBranch = git.repository.branch

val projectUrl = "https://github.com/vibe2code/PixelUpdater"
val applicationIdValue = "com.github.pixelupdater.pixelupdater"

val extraDir = layout.buildDirectory.map { it.dir("extra") }
val archiveDir = extraDir.map { it.dir("archive") }

android {
    namespace = applicationIdValue

    compileSdk = 37
    buildToolsVersion = "37.0.0"
    ndkVersion = "30.0.16248370"

    defaultConfig {
        applicationId = applicationIdValue
        minSdk = 33
        targetSdk = 36
        versionCode = gitVersionCode
        versionName = gitVersionName
        androidResources {
            localeFilters.addAll(listOf(
                "en", "ru", "uk"
            ))
        }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Local commits are never pushed, so a per-commit link would 404. The
        // version row opens the project itself.
        buildConfigField("String", "PROJECT_URL", "\"$projectUrl\"")

        // Where the app looks for new versions of itself, and the only place it
        // accepts them from.
        buildConfigField("String", "APP_UPDATE_URL", "\"$projectUrl/raw/update-links/release.json\"")
        buildConfigField("String", "APP_DOWNLOAD_PREFIX", "\"$projectUrl/releases/download/\"")
    }
    sourceSets {
        getByName("main") {
            assets {
                directories.add(layout.buildDirectory.dir("extra/archive").get().asFile.absolutePath)
            }
            proto {
                srcDir(File(rootDir, "protobuf"))
            }
        }
    }
    signingConfigs {
        create("release") {
            val keystore = System.getenv("RELEASE_KEYSTORE") ?: "/root/pixelupdater.keystore"
            storeFile = File(keystore).takeIf { it.exists() }
            storePassword = System.getenv("RELEASE_KEYSTORE_PASSPHRASE") ?: "pixelupdater"
            keyAlias = System.getenv("RELEASE_KEY_ALIAS") ?: "pixelupdater"
            keyPassword = System.getenv("RELEASE_KEY_PASSPHRASE") ?: "pixelupdater"
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")

            // Only use signing config if storeFile exists
            if (signingConfigs.getByName("release").storeFile?.exists() == true) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    compileOptions {
        sourceCompatibility(JavaVersion.VERSION_17)
        targetCompatibility(JavaVersion.VERSION_17)
    }
    externalNativeBuild {
        cmake {
            path("src/main/cpp/CMakeLists.txt")
        }
    }
    buildFeatures {
        aidl = true
        buildConfig = true
        viewBinding = true
    }
    lint {
        // The translations are always going to lag behind new strings being
        // added to values/strings.xml
        disable += "MissingTranslation"
    }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

protobuf {
    protoc {
        artifact = libs.protoc.get().toString()
    }

    generateProtoTasks {
        all().configureEach {
            builtins {
                create("java") {
                    option("lite")
                }
            }
        }
    }
}

dependencies {
    implementation(libs.androidx.activity)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.preference.ktx)
    implementation(libs.jsoup)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.libsu.core)
    implementation(libs.material)
    implementation(libs.protobuf.javalite)
}

val archive = tasks.register("archive") {
    inputs.property("gitVersionTriple.third", gitVersionTriple.third)

    val outputFile = archiveDir.map { it.file("archive.tar") }
    outputs.file(outputFile)

    doLast {
        val format = "tar_for_task_$name"

        ArchiveCommand.registerFormat(format, TarFormat())
        try {
            outputFile.get().asFile.outputStream().use {
                git.archive()
                    .setTree(git.repository.resolve(gitVersionTriple.third.name))
                    .setFormat(format)
                    .setOutputStream(it)
                    .call()
            }
        } finally {
            ArchiveCommand.unregisterFormat(format)
        }
    }
}

// AGP 9 removed the legacy variant API, so the packaging tasks are plain,
// variant-independent tasks that read the fixed release build outputs.
tasks.named("preBuild").configure {
    dependsOn(archive)
}

val releaseWorkDir = extraDir.map { it.dir("release") }
val releaseApkDir = layout.buildDirectory.dir("outputs/apk/release")
val releaseZipName = "${rootProject.name}-${gitVersionName}-release.zip"

val modulePropRelease = tasks.register("modulePropRelease") {
    inputs.property("projectUrl", projectUrl)
    inputs.property("gitBranch", gitBranch)
    inputs.property("rootProject.name", rootProject.name)
    inputs.property("applicationId", applicationIdValue)
    inputs.property("versionCode", gitVersionCode)
    inputs.property("versionName", gitVersionName)

    val outputFile = releaseWorkDir.map { it.file("module.prop") }
    outputs.file(outputFile)

    doLast {
        val props = LinkedHashMap<String, String>()
        props["id"] = applicationIdValue
        props["name"] = rootProject.name
        props["version"] = gitVersionName
        props["versionCode"] = gitVersionCode.toString()
        props["author"] = "Pixel Updater contributors"
        props["description"] = "Pixel OTA updater"
        props["updateJson"] = "${projectUrl}/raw/update-links/release.json"

        outputFile.get().asFile.writeText(
            props.map { "${it.key}=${it.value}" }.joinToString("\n"))
    }
}

val permissionsXmlRelease = tasks.register("permissionsXmlRelease") {
    inputs.property("applicationId", applicationIdValue)

    val outputFile = releaseWorkDir.map { it.file("privapp-permissions-${applicationIdValue}.xml") }
    outputs.file(outputFile)

    doLast {
        outputFile.get().asFile.writeText("""
            <?xml version="1.0" encoding="utf-8"?>
            <permissions>
                <privapp-permissions package="${applicationIdValue}">
                    <permission name="android.permission.ACCESS_CACHE_FILESYSTEM" />
                    <permission name="android.permission.MANAGE_CARRIER_OEM_UNLOCK_STATE" />
                    <permission name="android.permission.MANAGE_USER_OEM_UNLOCK_STATE" />
                    <permission name="android.permission.READ_OEM_UNLOCK_STATE" />
                    <permission name="android.permission.REBOOT" />
                </privapp-permissions>
            </permissions>
        """.trimIndent())
    }
}

val configXmlRelease = tasks.register("configXmlRelease") {
    inputs.property("applicationId", applicationIdValue)

    val outputFile = releaseWorkDir.map { it.file("config-${applicationIdValue}.xml") }
    outputs.file(outputFile)

    doLast {
        outputFile.get().asFile.writeText("""
            <?xml version="1.0" encoding="utf-8"?>
            <config>
                <allow-in-power-save package="${applicationIdValue}" />
                <hidden-api-whitelisted-app package="${applicationIdValue}" />
            </config>
        """.trimIndent())
    }
}

val zipRelease = tasks.register<Zip>("zipRelease") {
    inputs.property("rootProject.name", rootProject.name)
    inputs.property("applicationId", applicationIdValue)
    inputs.property("versionName", gitVersionName)

    archiveFileName.set(releaseZipName)
    destinationDirectory.set(layout.buildDirectory.dir("distributions/release"))

    // Make the zip byte-for-byte reproducible (note that the APK is still not reproducible)
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true

    dependsOn("assembleRelease")

    from(modulePropRelease.map { it.outputs })
    from(permissionsXmlRelease.map { it.outputs }) {
        into("system/etc/permissions")
    }
    from(configXmlRelease.map { it.outputs }) {
        into("system/etc/sysconfig")
    }
    from(releaseApkDir) {
        include("*.apk")
        into("system/priv-app/${rootProject.name}")
        // Ensure consistent APK naming in zip file
        rename { "${rootProject.name}.apk" }
    }

    val moduleDir = File(projectDir, "module")

    for (script in arrayOf("update-binary", "updater-script")) {
        from(File(moduleDir, script)) {
            into("META-INF/com/google/android")
        }
    }

    from(File(moduleDir, "boot_common.sh"))
    from(File(moduleDir, "customize.sh"))
    from(File(moduleDir, "post-fs-data.sh"))
    from(File(moduleDir, "uninstall.sh"))

    from(File(rootDir, "LICENSE"))
    from(File(rootDir, "README.md"))
}

tasks.register("signReleaseZip") {
    dependsOn(zipRelease)
    val output = zipRelease.get().outputs.files.singleFile
    val sig = File("$output.sig")
    doLast {
        if (sig.exists()) {
            sig.delete()
        }
        providers.exec {
            commandLine("ssh-keygen", "-Y", "sign", "-f", System.getenv("SIGNING_KEY"), "-P", System.getenv("SIGNING_KEY_PASSPHRASE"), "-n", "file", output)
        }.result.get()
    }
}

tasks.register("pushReleaseApp") {
    inputs.property("rootProject.name", rootProject.name)
    inputs.property("applicationId", applicationIdValue)

    dependsOn("assembleRelease")

    doLast {
        val apk = releaseApkDir.get().asFile.listFiles()
            ?.firstOrNull { it.name.endsWith(".apk") }
            ?: throw IllegalStateException("No release APK found in ${releaseApkDir.get().asFile}")

        val selectedDevice = getSelectedDevice()
        providers.exec {
            commandLine(androidComponents.sdkComponents.adb.get().asFile, "-s", selectedDevice, "push", apk, "/data/local/tmp")
        }.result.get()
        providers.exec {
            commandLine(androidComponents.sdkComponents.adb.get().asFile, "-s", selectedDevice, "shell", "su", "-c", "cp", "/data/local/tmp/${apk.name}", "/data/adb/modules/${applicationIdValue}/system/priv-app/${rootProject.name}")
        }.result.get()
        providers.exec {
            commandLine(androidComponents.sdkComponents.adb.get().asFile, "-s", selectedDevice, "shell", "am", "force-stop", applicationIdValue)
        }.result.get()
        providers.exec {
            commandLine(androidComponents.sdkComponents.adb.get().asFile, "-s", selectedDevice, "shell", "am", "start", "-n", "${applicationIdValue}/${applicationIdValue}.settings.SettingsActivity")
        }.result.get()
    }
}

tasks.register("pushReleaseZip") {
    dependsOn(zipRelease)
    val output = zipRelease.get().outputs.files.singleFile
    doLast {
        val selectedDevice = getSelectedDevice()
        providers.exec {
            println("Pushing ${output.name} to /data/local/tmp on device $selectedDevice ...")
            commandLine(androidComponents.sdkComponents.adb.get().asFile, "-s", selectedDevice, "push", output, "/data/local/tmp")
        }.result.get()
    }
}

tasks.register("flashRelease") {
    dependsOn("pushReleaseZip")
    val output = zipRelease.get().outputs.files.singleFile
    doLast {
        val selectedDevice = getSelectedDevice()
        providers.exec {
            println("Flashing ${output.name} to device $selectedDevice ...")
            commandLine(androidComponents.sdkComponents.adb.get().asFile, "-s", selectedDevice, "shell", "su", "-c", "magisk --install-module /data/local/tmp/${output.name}")
        }.result.get()
        providers.exec {
            println("Rebooting device $selectedDevice ...")
            commandLine(androidComponents.sdkComponents.adb.get().asFile, "-s", selectedDevice, "reboot")
        }.result.get()
    }
}

tasks.register("updateJsonRelease") {
    inputs.property("projectUrl", projectUrl)
    inputs.property("rootProject.name", rootProject.name)
    inputs.property("versionCode", gitVersionCode)
    inputs.property("versionName", gitVersionName)

    val outputDir = layout.buildDirectory.dir("distributions").get().asFile
    val jsonFile = File(outputDir, "release.json")

    outputs.file(jsonFile)

    doLast {
        val root = JSONObject()
        root.put("version", gitVersionName)
        root.put("versionCode", gitVersionCode)
        root.put("zipUrl", "${projectUrl}/releases/download/${gitVersionName}/${releaseZipName}")
        root.put("changelog", "${projectUrl}/raw/update-links/changelog.md")

        jsonFile.writer().use {
            root.write(it, 4, 0)
        }
    }
}
