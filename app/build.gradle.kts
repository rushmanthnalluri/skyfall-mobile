plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "dev.skyfall.portal"
    compileSdk = 36
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "dev.skyfall.portal"
        minSdk = 26
        targetSdk = 36
        versionCode = (project.findProperty("skyfall.versionCode") as String?)?.toIntOrNull() ?: 1
        versionName = (project.findProperty("skyfall.versionName") as String?) ?: "1.0.0"

        buildConfigField("boolean", "VOICE_ONLY", "false")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        val updateFeedUrl =
            (project.findProperty("skyfall.updateFeedUrl") as String?)
                ?: "https://github.com/rushmanthnalluri/skyfall-mobile/releases/latest/download/latest.json"
        buildConfigField(
            "String",
            "UPDATE_FEED_URL",
            "\"${updateFeedUrl.replace("\\", "\\\\").replace("\"", "\\\"")}\"",
        )
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        create("voiceRelease") {
            initWith(getByName("release"))
            applicationIdSuffix = ".voice"
            isDebuggable = false
            signingConfig = null
            matchingFallbacks += "release"
            buildConfigField("boolean", "VOICE_ONLY", "true")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = false
        disable += setOf("ObsoleteLintCustomCheck", "GradleDependency", "NewerVersionAvailable")
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.swiperefreshlayout)
    implementation(libs.java.websocket)
    implementation(libs.okhttp)
    implementation(libs.webrtc)
    implementation(libs.zxing.core)

    testImplementation(libs.junit)
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation(libs.json)
    testImplementation(libs.mockk)
    testImplementation(libs.robolectric) {
        // These JVM tests use Android shadows only, without the native graphics runtime.
        exclude(group = "org.robolectric", module = "nativeruntime-dist-compat")
    }
    testImplementation(libs.androidx.test.core)

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}

tasks.withType<Test>().configureEach {
    systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
    testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
