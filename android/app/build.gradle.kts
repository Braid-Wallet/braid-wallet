plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "org.twistcoin.wallet"
    compileSdk = 35
    defaultConfig {
        applicationId = "org.twistcoin.wallet.watchonly"
        minSdk = 26
        targetSdk = 35
        versionCode = 115
        versionName = "1.3.0"
    }
    buildFeatures { compose = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    packaging { resources.excludes += setOf("META-INF/AL2.0", "META-INF/LGPL2.1", "META-INF/DEPENDENCIES") }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.bitcoinj:bitcoinj-core:0.16.3")
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    debugImplementation("androidx.compose.ui:ui-tooling")
}

// Robolectric changes global security providers. Real JVM TLS checks require a fresh process.
val fulcrumTlsTest = tasks.register<org.gradle.api.tasks.testing.Test>("testFulcrumTls") {
    description = "Runs real loopback TLS transport checks in an isolated JVM."
    group = "verification"
    include("**/FulcrumTlsIntegrationTest.class")
    useJUnit()
}
afterEvaluate {
    val androidTests = tasks.named<org.gradle.api.tasks.testing.Test>("testDebugUnitTest").get()
    androidTests.exclude("**/FulcrumTlsIntegrationTest.class")
    androidTests.finalizedBy(fulcrumTlsTest)
    fulcrumTlsTest.configure {
        dependsOn(androidTests.taskDependencies.getDependencies(androidTests))
        testClassesDirs = androidTests.testClassesDirs
        classpath = androidTests.classpath
    }
}



















