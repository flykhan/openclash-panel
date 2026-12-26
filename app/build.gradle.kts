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

    // ---- 单元测试（纯 JVM，不需要设备 / 模拟器） ----
    // 只用 junit4：这些测试全是纯函数（GroupPicker / ConfigCipher），
    // 不需要 Robolectric（体积大、配置复杂），也不跑 androidTest。
    testImplementation("junit:junit:4.13.2")
    // 版本跟上面 coroutines-android 对齐，避免同一份协程库出现两个版本
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    // main 里的 ConfigCipher 用 org.json.JSONObject，它来自 android.jar。
    // 单测跑在 JVM 上，AGP 的 mockable android.jar 里所有方法都是 "Stub!" 抛异常，
    // 所以必须把真实实现放到测试类路径上，否则 ConfigCipher 一个用例都跑不起来。
    testImplementation("org.json:json:20240303")
}

tasks.withType<Test>().configureEach {
    // 默认只在失败时输出，CI / 本地都看不到「到底跑了哪些用例」，
    // 出现「BUILD SUCCESSFUL 但 0 个测试」这种假绿就没法发现。
    testLogging {
        events("passed", "skipped", "failed")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
