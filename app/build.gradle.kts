import java.util.Properties

plugins {
    id("com.android.application")
}

// Release signing is read from a properties file kept OUTSIDE the repository.
// Default location: ~/.android-keys/iss-finder.properties
// (override with -PissfinderKeystoreProps=/path/to/file). Without it, the
// release APK is built unsigned.
val keystorePropsFile = file(
    providers.gradleProperty("issfinderKeystoreProps").getOrElse(
        System.getProperty("user.home") + "/.android-keys/iss-finder.properties"
    )
)
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) keystorePropsFile.inputStream().use { load(it) }
}

android {
    namespace = "io.github.solutions418.issfinder"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.solutions418.issfinder"
        minSdk = 29
        targetSdk = 36
        versionCode = 2
        versionName = "1.1.0"
    }

    signingConfigs {
        if (keystorePropsFile.exists()) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            if (keystorePropsFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Don't embed Google's encrypted dependency metadata block in the APK.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    // Only for off-device rendering checks (ScreenshotTest); not part of the app.
    testImplementation("org.robolectric:robolectric:4.16")
}
