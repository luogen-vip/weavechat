import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val localProps = Properties()
val localPropsFile = rootProject.file("local.properties")
if (localPropsFile.exists()) {
    localPropsFile.inputStream().use { localProps.load(it) }
}
val weaveStorePassword: String = localProps.getProperty("weavechat.storePassword")
        ?: System.getenv("WEAVECHAT_STORE_PASSWORD") ?: ""
val weaveKeyPassword: String = localProps.getProperty("weavechat.keyPassword")
        ?: System.getenv("WEAVECHAT_KEY_PASSWORD") ?: weaveStorePassword

android {
    namespace = "com.luogen.weavechat"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.luogen.weavechat"
        minSdk = 26
        targetSdk = 34
        versionCode = 52
        versionName = "2.7.19"
        resConfigs("zh", "en")
    }

    signingConfigs {
        create("release") {
            storeFile = file("../keystore/weavechat.jks")
            storePassword = weaveStorePassword
            keyAlias = "weavechat"
            keyPassword = weaveKeyPassword
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
    }

    packaging {
        jniLibs {
            // 只带手机常见的两种 ABI，去掉 x86/x86_64 模拟器库，避免 APK 无谓变大
            excludes += setOf(
                "lib/x86/**", "lib/x86_64/**",
                "lib/mips/**", "lib/mips64/**",
                "lib/armeabi/**"
            )
        }
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/license.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
                "META-INF/notice.txt",
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "META-INF/*.kotlin_module"
            )
        }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.maxHeapSize = "1536m" }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

configurations.all {
    // Smack 的 xpp3 解析器与其它依赖带入的 xpp3_min 存在同名类，保留完整版 xpp3
    exclude(group = "xpp3", module = "xpp3_min")
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.webkit:webkit:1.11.0")
    implementation("androidx.cardview:cardview:1.0.0")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // 视频播放：系统 VideoView 只认部分编码，MP4/HEVC/MKV 经常直接报“播不了”。
    // Media3 自带 MP4/MKV/WebM/TS 等 extractor 和软解兜底，作为内置播放器。
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")

    // WebRTC：通话使用真实音视频媒体栈，不是系统拨号占位
    implementation("io.github.webrtc-sdk:android:125.6422.07")
    // Element Call / MatrixRTC 的 LiveKit SFU 客户端；2.16.0 与现有 WebRTC 125.6422.07 对齐。
    implementation("io.livekit:livekit-android:2.16.0") {
        // LiveKit 带的是 protobuf-javalite，OMEMO 的 signal-protocol 带的是 protobuf-java 2.5；
        // 两者包名完全相同，必须只保留一套运行时。用完整版 protobuf-java 3.22.3 同时满足二者。
        exclude(group = "com.google.protobuf", module = "protobuf-javalite")
    }

    // Matrix 官方 Rust 加密核心（Olm/Megolm、设备密钥、密钥请求都由它处理）
    implementation("org.matrix.rustcomponents:crypto-android:26.12.17")

    implementation("org.igniterealtime.smack:smack-android:4.4.8")
    implementation("org.igniterealtime.smack:smack-tcp:4.4.8")
    implementation("org.igniterealtime.smack:smack-im:4.4.8")
    implementation("org.igniterealtime.smack:smack-extensions:4.4.8")
    implementation("org.igniterealtime.smack:smack-sasl-provided:4.4.8")
    implementation("org.igniterealtime.smack:smack-experimental:4.4.8")
    implementation("org.igniterealtime.smack:smack-omemo:4.4.8")
    implementation("org.igniterealtime.smack:smack-omemo-signal:4.4.8")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.12.2")
    testImplementation("androidx.test:core:1.5.0")
    configurations.configureEach {
        resolutionStrategy.force("com.google.protobuf:protobuf-java:3.22.3")
    }

}
