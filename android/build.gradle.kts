// Plugin versions are pinned to a set known to work together:
// Gradle 8.9 (installed by CI, no wrapper jar in the repo), JDK 17,
// Android Gradle Plugin 8.7.3, Kotlin 2.0.21.
plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
}
