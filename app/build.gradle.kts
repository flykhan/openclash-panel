import java.util.Properties

plugins {
    id("com.android.application")
}

val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val hasReleaseKey = keystoreProps.isNotEmpty()

android {
    namespace = "com.flykhan.openclash"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.flykhan.openclash"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.4.0"
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = file(keystoreProps["storeFile"] as String)
                storePassword = keystoreProps["storePassword"] as String
                keyAlias = keystoreProps["keyAlias"] as String
                keyPassword = keystoreProps["keyPassword"] as String
            }
        }
    }

    buildTypes {
        debug {
            // debug 也用 release 签名，避免签名不一致导致 install -r 静默失败
            // （小米等 ROM 上 INSTALL_FAILED_UPDATE_INCOMPATIBLE 不会弹提示）
            if (hasReleaseKey) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        release {
            isMinifyEnabled = false
            if (hasReleaseKey) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.webkit:webkit:1.14.0")
    // Material 3：提供 DynamicColors（Android 12+ 系统取色）与 Material3 主题
    implementation("com.google.android.material:material:1.13.0")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    // sshj 在 Android 上走 Keystore 生成 DH/EC 临时密钥会炸，换 mwiede/jsch
    // （JSCh 的维护分支，自带 X25519/Ed25519 实现，不依赖 JCE provider）
    implementation("com.github.mwiede:jsch:0.2.21")
    // 原生侧 HTTP / WebSocket 客户端
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}
