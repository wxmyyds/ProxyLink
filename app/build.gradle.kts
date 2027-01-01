plugins {
    id("com.android.application") version "8.13.2"
    id("org.jetbrains.kotlin.android") version "2.2.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21"
}

val testVersion = providers.exec {
    workingDir(rootDir)
    commandLine("sh", "ci/version.sh")
}.standardOutput.asText.get().trim()
require(testVersion.matches(Regex("test-[0-9a-f]{7}")))

// The helper is a PIE executable, not a JNI API. Android must install it in the
// package-owned native library directory; never copy executable code into app data.
val subscriptionOutput = layout.buildDirectory.dir("generated/subscription")
val buildSubscriptionController by tasks.registering(Exec::class) {
    workingDir(rootDir)
    inputs.files(fileTree("subscription"), rootProject.file("ci/build-subscription.sh"))
    outputs.dir(subscriptionOutput)
    commandLine("bash", "ci/build-subscription.sh", subscriptionOutput.get().asFile.absolutePath)
}

android {
    namespace = "io.github.wxmyyds.proxylink"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.wxmyyds.proxylink"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = testVersion
    }
    sourceSets.getByName("main") {
        jniLibs.srcDir(subscriptionOutput.map { it.dir("jniLibs") })
        assets.srcDir(subscriptionOutput.map { it.dir("assets") })
    }
    packaging.jniLibs {
        useLegacyPackaging = true
        keepDebugSymbols += "**/libproxylink_subscription.so"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // A disposable signing key keeps the optimized test build installable.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
tasks.named("preBuild") { dependsOn(buildSubscriptionController) }
kotlin { jvmToolchain(17) }

tasks.withType<Test>().configureEach {
    testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
}

dependencies {
    compileOnly("io.github.libxposed:api:101.0.1")
    implementation("io.github.libxposed:service:101.0.0")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.compose.foundation:foundation:1.9.5")
    implementation("androidx.compose.animation:animation:1.9.5")
    implementation("androidx.compose.material3:material3:1.5.0-alpha12")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.re2j:re2j:1.9")
    implementation("com.materialkolor:material-kolor:4.0.5")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16.1")
    testImplementation("androidx.compose.ui:ui-test-junit4:1.9.5")
    testImplementation("org.json:json:20240303")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
