plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.karumbil.live"
    compileSdk = 36
    defaultConfig { applicationId = "com.karumbil.live"; minSdk = 29; targetSdk = 35; versionCode = 2; versionName = "2.1" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation("com.github.pedroSG94.RootEncoder:library:2.8.1")
    implementation("com.github.pedroSG94.RootEncoder:extra-sources:2.8.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-ktx:1.10.1")
}
