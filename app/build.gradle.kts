import java.net.URI
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

val signingProps = Properties().apply {
    val f = rootProject.file("signing/signing.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

val integration = providers.gradleProperty("groupPilotIntegration").orNull == "true"

android {
    namespace = "com.example.mycoursepractice"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.mycoursepractice"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "com.example.mycoursepractice.GroupPilotTest"
    }

    signingConfigs {
        if (!signingProps.isEmpty) {
            create("release") {
                storeFile = rootProject.file(signingProps.getProperty("storeFile"))
                storePassword = signingProps.getProperty("storePassword")
                keyAlias = signingProps.getProperty("keyAlias")
                keyPassword = signingProps.getProperty("keyPassword")
            }
        }
    }

    val apiUrl = providers.gradleProperty("groupPilotApiUrl").orElse("").get().trimEnd('/')
    if (apiUrl.isNotBlank()) {
        val uri = URI(apiUrl)
        require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.rawUserInfo == null &&
            uri.rawQuery == null && uri.rawFragment == null && uri.rawPath.isNullOrEmpty() &&
            (uri.port == -1 || uri.port in 1..65535)) { "groupPilotApiUrl must be an HTTPS origin" }
    }
    defaultConfig.resValue("string", "api_base_url", apiUrl)
    buildFeatures { resValues = true }
    buildTypes {
        debug {
            if (integration) applicationIdSuffix = ".integration"
            resValue("string", "api_base_url", if (integration) "http://10.0.2.2:18080" else apiUrl.ifEmpty { "http://10.0.2.2:8080" })
        }
        release {
            // AGP 9 的 optimization/packageScope 会对 androidx/kotlin 做重打包，
            // 实测会让 Kotlin 内部类跨包访问失败（IllegalAccessError）导致启动崩溃，
            // 保持默认打包范围。
            if (!signingProps.isEmpty) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    lint {
        // 离线环境里 lint-gradle 不在缓存中，release 的 lintVital 会直接失败
        checkReleaseBuilds = false
        abortOnError = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.dynamicanimation)
    implementation(libs.material)
    testImplementation(libs.junit)
}
