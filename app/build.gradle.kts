plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Номер сборки и репозиторий обновлений подставляет GitHub Actions:
//   -PvCode=123 -PvName=1.0.23 -PupdateRepo=owner/repo
// Ключ подписи берётся из переменных окружения (секреты репозитория), в репозитории его нет.
val vCode = (project.findProperty("vCode") as String?)?.toIntOrNull() ?: 1
val vName = (project.findProperty("vName") as String?) ?: "1.0.0-dev"
val updateRepo = (project.findProperty("updateRepo") as String?) ?: ""
val ksFile = System.getenv("TB_KEYSTORE")?.let { file(it) }

android {
    namespace = "ua.touchbridge"
    compileSdk = 34

    defaultConfig {
        applicationId = "ua.touchbridge"
        minSdk = 21
        targetSdk = 34
        versionCode = vCode
        versionName = vName
        buildConfigField("String", "UPDATE_REPO", "\"$updateRepo\"")
    }
    buildFeatures { buildConfig = true }

    signingConfigs {
        if (ksFile != null && ksFile.exists()) {
            create("release") {
                storeFile = ksFile
                storePassword = System.getenv("TB_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("TB_KEY_ALIAS")
                keyPassword = System.getenv("TB_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint { abortOnError = false; checkReleaseBuilds = false }
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
