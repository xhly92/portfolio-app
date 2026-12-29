import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

/**
 * App 内置的后端连接配置：用户不需要在界面里填服务器地址和 Token。
 * - 地址默认指向已部署的后端；调试本机后端时在 local.properties 写 `pf.apiBaseUrl=http://192.168.x.x:8000`
 * - Token 不入库：从本机 local.properties 的 `pf.apiToken`（或环境变量 PF_API_TOKEN）注入，缺失时 App 内提示「服务未配置」
 */
val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun buildConfigValue(propKey: String, envKey: String, default: String): String {
    val raw = localProps.getProperty(propKey) ?: System.getenv(envKey) ?: default
    return "\"" + raw.trim().replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}

android {
    namespace = "com.pfapp.portfolio"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.pfapp.portfolio"
        minSdk = 26
        targetSdk = 35
        versionCode = 154
        versionName = "1.48.13"

        // 内置服务地址与访问凭证（打在 BuildConfig 里，运行时无需配置）
        buildConfigField(
            "String",
            "API_BASE_URL",
            buildConfigValue("pf.apiBaseUrl", "PF_API_BASE_URL", "http://34.92.172.102:8000/"),
        )
        buildConfigField(
            "String",
            "API_TOKEN",
            buildConfigValue("pf.apiToken", "PF_API_TOKEN", ""),
        )
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        // v1.48.12：自用 / 性能验证包——与 release 一样开启 R8 与资源压缩、isDebuggable=false（剥离 Debug ART 底噪），
        // 但沿用 debug 签名，可与已装的 app-debug.apk 覆盖安装（adb install -r）。
        // 产物：android/app/build/outputs/apk/staging/app-staging.apk
        create("staging") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            matchingFallbacks += listOf("release")
        }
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
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// Room 表结构导出：schema 变更时把 JSON 一起提交，便于追踪本地库迁移（docs/15 §3.1）
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.haze)
    debugImplementation(libs.androidx.ui.tooling)

    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.biometric)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)

    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}



