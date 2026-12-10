plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    `maven-publish`
}

android {
    namespace = "com.piperos.services.sdk"
    compileSdk {
        version = release(37)
    }
    defaultConfig {
        minSdk = 29
    }
    buildFeatures {
        aidl = true
    }
}

publishing {
    publications {
        create<MavenPublication>("release") {
            groupId = "com.piperostool"
            artifactId = "services-sdk"
            version = "1.0.3-PRE"
            afterEvaluate { from(components["release"]) }
        }
    }
    repositories {
        mavenLocal()
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11
    }
}
