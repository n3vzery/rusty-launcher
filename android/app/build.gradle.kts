plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.n3vzery.rustylauncher"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.n3vzery.rustylauncher"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "0.1.1"
    }

    buildTypes {
        release {
            // No shrinking yet: the JNI entry points are reached by name
            // from Kotlin, so obfuscation needs keep rules first.
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    // The Rust cdylib is built by cargo-ndk into src/main/jniLibs
    // (arm64-v8a and x86_64) before Gradle runs, locally and in CI.
    // No androidx dependencies on purpose: the shell is framework Views
    // only, which keeps the APK small and the build simple.
}

dependencies {
}
