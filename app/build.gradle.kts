plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

fun readBuildOpt(key: String): String {
    return (providers.gradleProperty(key).orNull ?: System.getenv(key)).orEmpty().trim()
}

android {
    namespace = "dev.devinknox.mijiameshbridge"
    compileSdk = 34

    defaultConfig {
        applicationId = "dev.devinknox.mijiameshbridge"
        minSdk = 31
        targetSdk = 34
        versionCode = readBuildOpt("APP_VERSION_CODE").toIntOrNull() ?: 10100
        versionName = readBuildOpt("APP_VERSION_NAME").ifEmpty { "1.1.0" }
    }

    buildFeatures {
        compose = true
    }

    signingConfigs {
        create("release") {
            val storePath = readBuildOpt("RELEASE_KEYSTORE_PATH")
            if (storePath.isNotEmpty()) {
                val ksFile = file(storePath)
                if (ksFile.isFile) {
                    storeFile = ksFile
                    storePassword = readBuildOpt("RELEASE_KEYSTORE_PASSWORD")
                    keyAlias = readBuildOpt("RELEASE_KEY_ALIAS")
                    keyPassword = readBuildOpt("RELEASE_KEY_PASSWORD")
                }
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        release {
            // 启用代码与资源压缩，同时在无正式密钥环境变量时回退调试签名以便直接安装
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release").takeIf { it.storeFile != null }
                ?: signingConfigs.getByName("debug")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    compileOnly(files("libs/xposed-api-82.jar"))

    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
