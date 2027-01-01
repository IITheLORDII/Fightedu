import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

/**
 * Yayın imzası depoda tutulmaz: anahtar deposu ve şifreler ortam değişkenlerinden (CI gizli değişkenleri)
 * ya da ~/.gradle/gradle.properties'ten okunur. Tanımlı değilse yayın APK'sı imzasız üretilir.
 */
fun secret(name: String): String? =
    (System.getenv(name) ?: providers.gradleProperty(name).orNull)?.takeIf { it.isNotBlank() }

val releaseKeystore = secret("FIGHTEDU_KEYSTORE")?.let { file(it) }?.takeIf { it.isFile }

android {
    namespace = "com.fightedu"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.fightedu"
        minSdk = 26
        // Google Play: Ağustos 2026'dan itibaren yeni sürümler Android 16 (API 36) hedeflemeli
        targetSdk = 36
        versionCode = 3
        versionName = "1.2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = secret("FIGHTEDU_KEYSTORE_PASSWORD")
                keyAlias = secret("FIGHTEDU_KEY_ALIAS")
                keyPassword = secret("FIGHTEDU_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            // Robolectric testleri (veritabanı geçişi, arayüz) uygulama kaynaklarına ve asset'lere erişir
            isIncludeAndroidResources = true
            all {
                // Robolectric, Android çalışma ortamını (~150 MB) test sırasında kendisi indirir; Maven Central bu
                // büyük dosyada sık sık 429 döndürdüğü için Google'ın resmi Maven Central aynası kullanılır
                it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
                it.systemProperty("robolectric.dependency.repo.id", "maven-central-google-mirror")
            }
        }
    }

    sourceSets {
        // Room geçiş testleri (Robolectric) dışa aktarılmış şemaları uygulamanın asset'lerinden okur;
        // yalnızca debug yapısına eklenir, release APK'da şema dosyası bulunmaz
        getByName("debug").assets.srcDir("$projectDir/schemas")
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
        warningsAsErrors = false
    }
}

ksp {
    // Room şemaları sürüm kontrolünde: otomatik geçişler ve geçiş testleri bunları kullanır
    arg("room.schemaLocation", "$projectDir/schemas")
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.health.connect)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.junit)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.androidx.work.testing)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
