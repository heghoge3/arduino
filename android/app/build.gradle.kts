plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val releaseStorePath = providers.environmentVariable("VABUGEODE_KEYSTORE_PATH").orNull
val releaseStorePassword = providers.environmentVariable("VABUGEODE_STORE_PASSWORD").orNull
val releaseKeyPassword = providers.environmentVariable("VABUGEODE_KEY_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("VABUGEODE_KEY_ALIAS").orElse("vabugeode").get()

// Do not ship firmware or an update path in the separate UI evaluation build.
val labAssets = tasks.register<Sync>("prepareLabAssets") {
    from("src/main/assets") { exclude("firmware/**") }
    into(layout.buildDirectory.dir("generated/labAssets"))
}

android {
    namespace = "com.vabugeode.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.vabugeode.app"
        buildConfigField("boolean", "INTERFACE_LAB", "false")
        minSdk = 26
        targetSdk = 35
        versionCode = 98
        versionName = "0.10.75"
        // Только ARM: телефоны (Infinix Note 30 — arm64). Уменьшает APK из-за нативной карты
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        create("release") {
            releaseStorePath?.let { storeFile = file(it) }
            storeType = "PKCS12"
            storePassword = releaseStorePassword
            keyPassword = releaseKeyPassword
            keyAlias = releaseKeyAlias
        }
    }

    buildTypes {
        create("lab") {
            initWith(getByName("debug"))
            matchingFallbacks += "debug"
            applicationIdSuffix = ".lab"
            versionNameSuffix = "-lab.1"
            buildConfigField("boolean", "INTERFACE_LAB", "true")
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
        }
        getByName("release") {
            signingConfig = signingConfigs.getByName("release")
        }
    }

    sourceSets {
        getByName("main").assets.setSrcDirs(emptyList<String>())
        for (type in listOf("release", "debug")) getByName(type).assets.srcDir("src/main/assets")
        getByName("lab").assets.srcDir(labAssets)
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        // Скриншот-тесты экранов на JVM (Robolectric), без телефона
        unitTests.isIncludeAndroidResources = true
    }
}

val requireReleaseSigning by tasks.registering {
    doLast {
        check(!releaseStorePath.isNullOrBlank() && file(releaseStorePath).isFile &&
            !releaseStorePassword.isNullOrBlank() && !releaseKeyPassword.isNullOrBlank()) {
            "Release signing is required. See docs/android-signing.md; unsigned/debug fallback is disabled."
        }
    }
}
tasks.matching { it.name == "validateSigningRelease" || it.name == "packageRelease" }
    .configureEach { dependsOn(requireReleaseSigning) }

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    // Локальная база: последние данные видны без гаджета и после перезапуска
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    // Карта: MapLibre (позже — офлайн-файл PMTiles/MBTiles)
    implementation("org.maplibre.gl:android-sdk:11.13.5")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    debugImplementation("androidx.compose.ui:ui-tooling")
}

// The source revision used for the approved APK encodes its nightly number at packaging time.
androidComponents.onVariants(androidComponents.selector().withBuildType("lab")) { variant ->
    variant.outputs.forEach {
        it.versionCode.set(106)
        it.versionName.set("0.10.75-night.11-lab.1")
    }
}
