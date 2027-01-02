import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}

tasks.test {
    // İçerik testleri, uygulamanın gerçek asset dosyalarını doğrular.
    val assets = file("../app/src/main/assets")
    systemProperty("fightedu.assets", assets.absolutePath)
    // asset'ler değişince testler yeniden çalışsın (yoksa Gradle "güncel" sayıp atlıyor)
    inputs.dir(assets).withPropertyName("contentAssets").withPathSensitivity(PathSensitivity.RELATIVE)
}
