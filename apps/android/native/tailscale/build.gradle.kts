plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

// Responsibility (Phase 1+): contain the Go/Tailscale integration and the
// Android bridge. Keep this boundary very small. This module hosts the
// gomobile build step and the generated AAR from native/tailscale/go.
//
// Note: the module path is `native/tailscale`; the namespace cannot use
// `native` because it is a Java keyword.
android {
    namespace = "org.hearthlane.tailscale"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
    }

    buildFeatures {
        // BuildConfig.DEBUG gates the DNS debug logs in the Go bridge.
        buildConfig = true
    }

    testOptions {
        // Android framework calls return defaults (no "not mocked" crashes) in
        // the plain-JVM unit tests of the bridge module.
        unitTests.isReturnDefaultValues = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// Builds the embedded Tailscale AAR from Go via gomobile. Run it standalone
// with: ./native/tailscale/go/build-android.sh
// To build with the isolated patched Go toolchain (netlinkrib experiment):
//   ./gradlew -PgoToolchainRoot=/workspace/go-patched :app:assembleDebug
val goAar = layout.buildDirectory.file("tsembed.aar")
val explodedDir = layout.buildDirectory.dir("tsembed-exploded")
val goClassesJar = explodedDir.map { it.file("classes.jar") }

// The netlinkrib fix (README.md, Tailscale networking) is required to run tsnet
// on Android 11+: the embedded node uses the netlink route/interface query that
// Android SELinux denies, so a stock Go toolchain produces a device-broken APK.
// The isolated patched toolchain at <repo>/go-patched is used by default when
// present; an explicit -PgoToolchainRoot still wins. There is NO fallback to the
// stock toolchain: a build without a valid patched toolchain FAILS FAST
// (validateTailscaleToolchain). The generated native library is re-verified on
// every build (verifyTailscaleNetlinkFallback) so an unpatched or stale AAR can
// never reach an APK.
val explicitPatchedGo =
    providers.gradleProperty("goToolchainRoot").orNull?.trim()?.takeIf { it.isNotBlank() }
// Canonical patched-toolchain location: <monorepo root>/go-patched (matches the
// documented -PgoToolchainRoot=/workspace/go-patched usage). The Gradle root
// lives at apps/android, so the repository root is two levels up; a standalone
// checkout falls back to the Gradle root (legacy location).
val repoRootDir = run {
    val parent = rootProject.projectDir.parentFile
    parent?.parentFile?.takeIf { File(it, "apps").isDirectory } ?: rootProject.projectDir
}
val defaultPatchedGo = File(repoRootDir, "go-patched")
val resolvedGoToolchain: String? =
    explicitPatchedGo ?: defaultPatchedGo.takeIf { File(it, "bin/go").isFile }?.absolutePath

// Guard script single-sources the pre-compile validation and the post-build
// symbol verification so build checks and their fixture tests agree.
val checkScript = file("go/check-native-build.sh")

private fun runGuard(command: List<String>, label: String) {
    val proc = ProcessBuilder(command)
        .directory(rootProject.projectDir)
        .redirectErrorStream(true)
        .start()
    val output = StringBuilder()
    proc.inputStream.bufferedReader().use { reader ->
        var line: String?
        while (reader.readLine().also { line = it } != null) {
            output.appendLine(line)
        }
    }
    val code = proc.waitFor()
    if (code != 0) {
        throw GradleException("native Tailscale guard failed: $label\n${output.toString().trimEnd()}")
    }
}

// Fails BEFORE native compilation unless a valid patched Go toolchain is
// available. Always runs (no declared outputs), so it can never be skipped.
val validateTailscaleToolchain by tasks.registering {
    group = "build"
    description = "Fails the build unless a patched Go toolchain (CL 507415) is available for tsnet."
    outputs.upToDateWhen { false }
    doLast {
        runGuard(
            listOf(checkScript.absolutePath, "validate", "--root", resolvedGoToolchain ?: defaultPatchedGo.absolutePath),
            "a patched Go toolchain is required (see the task output for reproduction steps)",
        )
    }
}

val goBind by tasks.registering(Exec::class) {
    group = "build"
    description = "Builds the Tailscale embedded AAR from Go via gomobile."
    dependsOn(validateTailscaleToolchain)
    workingDir = file("go")
    commandLine("bash", "build-android.sh")
    inputs.dir(layout.projectDirectory.dir("go"))
    inputs.property("goToolchainRoot", resolvedGoToolchain ?: "NONE")
    outputs.file(goAar)
    doFirst {
        val root = resolvedGoToolchain
            ?: throw GradleException("patched Go toolchain missing; validateTailscaleToolchain should have failed first")
        environment("PATCHED_GOROOT", root)
    }
}

// The gomobile AAR is unpacked into jniLibs + a classes jar instead of being
// consumed as a local .aar dependency: AGP rejects direct local .aar
// dependencies when packaging this module's own AAR.
val extractGoAar by tasks.registering {
    group = "build"
    description = "Unpacks the gomobile AAR into jniLibs and a classes jar."
    dependsOn(goBind)
    inputs.file(goAar)
    outputs.dir(explodedDir)
    doLast {
        val dest = explodedDir.get().asFile
        dest.deleteRecursively()
        dest.mkdirs()
        copy {
            from(zipTree(goAar.get().asFile))
            into(dest)
        }
    }
}

android {
    sourceSets {
        getByName("main") {
            jniLibs.srcDir(explodedDir.map { it.dir("jni") })
        }
    }
}

// Verifies that the generated native libraries actually contain the Android
// netlink fallback (net.interfaceTableAndroid). Always runs (no declared
// outputs): even an up-to-date AAR is re-verified, so a stale or unpatched
// native library can never be silently reused in an APK. Wired into preBuild
// and thus into every assemble/test/lint task of this module.
val verifyTailscaleNetlinkFallback by tasks.registering {
    group = "build"
    description = "Fails unless libgojni.so contains the Android netlink fallback symbol."
    dependsOn(extractGoAar)
    dependsOn(validateTailscaleToolchain)
    outputs.upToDateWhen { false }
    doLast {
        val goBin = File(
            resolvedGoToolchain
                ?: throw GradleException("patched Go toolchain missing; validateTailscaleToolchain should have failed first"),
            "bin/go",
        ).absolutePath
        val exploded = explodedDir.get().asFile
        val libs = listOf(
            File(exploded, "jni/arm64-v8a/libgojni.so"),
            File(exploded, "jni/x86_64/libgojni.so"),
        )
        for (lib in libs) {
            check(lib.isFile) { "expected native library missing: ${lib.absolutePath}" }
            runGuard(
                listOf(checkScript.absolutePath, "verify", "--go", goBin, "--so", lib.absolutePath),
                "native library verification failed (see the task output)",
            )
        }
    }
}

tasks.named("preBuild") {
    dependsOn(extractGoAar)
    dependsOn(verifyTailscaleNetlinkFallback)
}

dependencies {
    implementation(project(":core:connectivity"))
    implementation(project(":core:frigate"))
    implementation(libs.kotlinx.coroutines.core)
    // api (not implementation): the generated gomobile binding classes
    // (org.hearthlane.tsembed.*) are part of this module's public surface;
    // the app compiles against them directly (see the 9.2 spike endpoint).
    api(files(goClassesJar) { builtBy(extractGoAar) })
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
