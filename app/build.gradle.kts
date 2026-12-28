plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "dev.redline.obd"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.redline.obd"
        minSdk = 24
        targetSdk = 36
        versionCode = 21
        versionName = "0.5.10"
    }

    signingConfigs {
        // The release key comes from environment variables: tools/drop-release.sh, or the Release
        // workflow when the key is in the repository secrets. See docs/wiki/Releasing.md.
        System.getenv("REDLINE_KEYSTORE")?.let { ks ->
            create("release") {
                storeFile = file(ks)
                storePassword = System.getenv("REDLINE_STORE_PASSWORD")
                keyAlias = System.getenv("REDLINE_KEY_ALIAS")
                keyPassword = System.getenv("REDLINE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Release key when one is provided, otherwise the debug key so a local build still installs.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    lint {
        // CI publishes the lint report for review; findings don't fail the build.
        abortOnError = false
        checkReleaseBuilds = false
        htmlReport = true
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            val screens = providers.gradleProperty("screens").getOrElse("false")
            it.systemProperty("screens", screens)
            // Screenshot rendering downloads an Android runtime; only run it when asked (-Pscreens=true).
            if (screens != "true") it.filter.excludeTestsMatching("*ScreenshotTest")
            it.maxHeapSize = "2g"
            it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
        }
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    // Versions are in gradle/libs.versions.toml.
    implementation(platform(libs.compose.bom))
    implementation(libs.core.ktx)
    implementation(libs.activity.compose)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.core)
    implementation(libs.coroutines.android)
    // Maps for drive logs (Apache 2.0, OpenStreetMap tiles; no Google Play Services needed)
    implementation(libs.osmdroid)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    // UI screenshots on the JVM (Robolectric native graphics); see ScreenshotTest
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
