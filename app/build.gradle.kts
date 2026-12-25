plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.magicshot.ai"
    compileSdk = 34
    defaultConfig { applicationId = "com.magicshot.ai"; minSdk = 29; targetSdk = 34; versionCode = 1; versionName = "0.1" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.activity:activity-ktx:1.9.0")
    for (m in listOf("camera-camera2", "camera-lifecycle", "camera-video", "camera-view"))
        implementation("androidx.camera:$m:1.3.4")
    implementation("com.google.mlkit:face-detection:16.1.7")
    implementation("com.google.mlkit:pose-detection:18.0.0-beta5")
    implementation("com.google.mlkit:image-labeling:17.0.9")
}
