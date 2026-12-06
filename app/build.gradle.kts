import org.jetbrains.kotlin.gradle.dsl.JvmTarget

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
    compileSdk = 36

    defaultConfig {
        applicationId = "ua.touchbridge"
        minSdk = 21
        targetSdk = 36
        versionCode = vCode
        versionName = vName
    }
    buildFeatures { buildConfig = true }

    // Две сборки из одного кода:
    //  github — APK с GitHub: обновляется сама, Pro включён (для своих и тестировщиков);
    //  play   — AAB для Google Play: без самообновления (правила Play), Pro — покупка в приложении.
    flavorDimensions += "store"
    productFlavors {
        create("github") {
            dimension = "store"
            buildConfigField("String", "UPDATE_REPO", "\"$updateRepo\"")
            buildConfigField("String", "STORE", "\"github\"")
        }
        create("play") {
            dimension = "store"
            // Play Billing 8.1+ требует Android 6
            minSdk = 23
            buildConfigField("String", "UPDATE_REPO", "\"\"")
            buildConfigField("String", "STORE", "\"play\"")
        }
    }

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
    lint { abortOnError = false; checkReleaseBuilds = false }
    testOptions { unitTests.isReturnDefaultValues = true }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    // покупка Pro в Google Play — только в сборке play
    "playImplementation"("com.android.billingclient:billing:9.1.0")
    // пробный Pro: дата начала переживает переустановку на этом телефоне и переезжает на новый (store/BlockStoreTrial)
    "playImplementation"("com.google.android.gms:play-services-auth-blockstore:16.4.0")
    testImplementation("junit:junit:4.13.2")
}
