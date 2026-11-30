import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.localflow"
    compileSdk = 34
    ndkVersion = "26.1.10909125"

    defaultConfig {
        applicationId = "com.localflow"
        minSdk = 26
        targetSdk = 34
        versionCode = 4
        versionName = "1.1.1"
        ndk { abiFilters += (project.findProperty("testAbi") as String? ?: "arm64-v8a") }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_shared")
            }
        }
    }

    val ksFile = rootProject.file("keystore.properties")
    signingConfigs {
        if (ksFile.exists()) {
            create("release") {
                val p = Properties().also { pr -> ksFile.inputStream().use { pr.load(it) } }
                storeFile = rootProject.file(p.getProperty("storeFile"))
                storePassword = p.getProperty("storePassword")
                keyAlias = p.getProperty("keyAlias")
                keyPassword = p.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (ksFile.exists()) signingConfig = signingConfigs.getByName("release")
        }
    }
    externalNativeBuild {
        cmake {
            path = file("../native/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    packaging {
        jniLibs.useLegacyPackaging = false
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
    testOptions {
        unitTests {
            isReturnDefaultValues = true; isIncludeAndroidResources = true
            // Robolectric UI tests: use a pre-downloaded framework jar if present (offline / rate-limited networks)
            val dir = System.getenv("ROBOLECTRIC_DEPS_DIR") ?: "/home/user/robo-deps"
            if (File(dir).isDirectory) all { it.systemProperty("robolectric.offline", "true"); it.systemProperty("robolectric.dependency.dir", dir) }
        }
    }
}

// ---- Fallback native lib (plain armv8-a, no dotprod) for older mid-range chips -------------------
// The main lib is built with armv8.2-a+fp16+dotprod via externalNativeBuild. CPUs without dotprod
// (e.g. Cortex-A53/A73 devices) would crash with SIGILL, so a second lib is built here and the
// app picks one at runtime from /proc/cpuinfo (see WhisperJni.kt).
val fallbackOut = layout.buildDirectory.dir("fallbackJni")
val buildFallbackNative = tasks.register("buildFallbackNative") {
    val nativeDir = rootProject.file("native")
    val outDir = fallbackOut.get().asFile
    val sdk = android.sdkDirectory
    val ndk = android.ndkDirectory
    inputs.dir(nativeDir.resolve("whisper.cpp/src")); inputs.file(nativeDir.resolve("CMakeLists.txt")); inputs.file(nativeDir.resolve("whisper_jni.cpp"))
    outputs.dir(outDir)
    doLast {
        val cmake = sdk.resolve("cmake/3.22.1/bin/cmake").absolutePath
        val ninja = sdk.resolve("cmake/3.22.1/bin/ninja").absolutePath
        val bdir = outDir.resolve("_build"); bdir.mkdirs()
        val libDir = outDir.resolve("arm64-v8a"); libDir.mkdirs()
        fun run(vararg c: String) {
            val r = ProcessBuilder(*c).redirectErrorStream(true).start()
            val out = r.inputStream.bufferedReader().readText()
            if (r.waitFor() != 0) throw GradleException("fallback native build failed:\n" + out.takeLast(3000))
        }
        run(cmake, "-S", nativeDir.absolutePath, "-B", bdir.absolutePath, "-G", "Ninja", "-DCMAKE_MAKE_PROGRAM=$ninja",
            "-DCMAKE_TOOLCHAIN_FILE=${ndk.resolve("build/cmake/android.toolchain.cmake")}",
            "-DANDROID_ABI=arm64-v8a", "-DANDROID_PLATFORM=android-26", "-DANDROID_STL=c++_shared",
            "-DCMAKE_BUILD_TYPE=Release", "-DLOCALFLOW_ARM_ARCH=armv8-a", "-DLOCALFLOW_LIB_NAME=localflow_jni_v8",
            "-DCMAKE_LIBRARY_OUTPUT_DIRECTORY=${libDir.absolutePath}")
        run(cmake, "--build", bdir.absolutePath, "--target", "localflow_jni_v8")
    }
}
if (project.findProperty("testAbi") == null) {
    android.sourceSets.getByName("main").jniLibs.srcDir(fallbackOut)
    tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(buildFallbackNative) }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
