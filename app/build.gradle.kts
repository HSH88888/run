plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.hsh.mytape"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.hsh.mytape.d3"
        minSdk = 26
        targetSdk = 34
        versionCode = 4
        versionName = "1.0.3"
        resourceConfigurations += listOf("ko", "en")
        // 판단 엔진(.so)은 폰(arm64)에만 싣는다 — 다른 CPU 에서는 Kotlin 대신이 돈다
        // 폰은 arm64, 자동 빌드의 가상 폰(에뮬레이터) 시뮬레이션은 x86_64
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    signingConfigs {
        create("tape") {
            storeFile = file("mytape.keystore")
            storePassword = "mytape2026"
            keyAlias = "mytape"
            keyPassword = "mytape2026"
        }
    }

    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("tape") }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("tape")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    buildFeatures { compose = true }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.maxParallelForks = 1
            it.jvmArgs("-XX:ActiveProcessorCount=1", "-XX:MaxMetaspaceSize=384m", "-Xmx1100m")
            System.getenv("HOME")?.let { h -> it.systemProperty("user.home", h) }
            it.maxHeapSize = System.getenv("MYTAPE_TEST_HEAP") ?: "2g"
            val jtmp = file("$rootDir/build/tmp-test").apply { mkdirs() }
            it.systemProperty("java.io.tmpdir", jtmp.absolutePath)
            // 컴퓨터용 .so (rust/build.sh --host) — C 다리를 시험에서 그대로 확인한다
            it.systemProperty("java.library.path", file("$rootDir/build/host-lib").absolutePath)
        }
    }
}

dependencies {
    val bom = platform("androidx.compose:compose-bom:2024.09.00")
    implementation(bom)
    implementation("androidx.core:core-ktx:1.13.1")
    // 유튜브 페이지가 뜨기 전에 스크립트를 심는다 (document start)
    implementation("androidx.webkit:webkit:1.11.0")
    implementation("androidx.activity:activity-compose:1.9.2")
    // 폴드 앞면/안쪽 화면 알기 (FoldingFeature)
    implementation("androidx.window:window:1.3.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    testImplementation(bom)
    testImplementation("junit:junit:4.13.2")
    // 가상 폰(Robolectric) 위에서 Compose 화면을 그려 사진으로 남긴다
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("org.robolectric:robolectric:4.13")

}
