import java.util.Properties

plugins {
    alias(libs.plugins.androidApplication)
}

// User 2027-01-01: "what the app is able to stop to save battery during sleep like Bluetooth and Wifi". Android lets no
// application of a recent target turn either off: this one, with no screen of its own, targets an older Android for that
// alone, and does it only when OmniApp asks (`RadiosReceiver`). Signed as OmniApp is, or it is not answered.
val signingProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(propKey: String, envKey: String): String? = signingProps.getProperty(propKey) ?: System.getenv(envKey)
val releaseStorePath = signingValue("omniapp.releaseKeystore", "OMNIAPP_RELEASE_KEYSTORE")

android {
    namespace = "org.example.project.radios"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "org.example.project.radios"
        minSdk = libs.versions.android.minSdk.get().toInt()
        // Never raised: `WifiManager.setWifiEnabled` answers nothing from 29 on, `BluetoothAdapter.disable` nothing from 33 on.
        targetSdk = 28
        versionCode = 1
        versionName = "1.0"
    }
    // The old target is the point of this application, and it is published on no store.
    lint { checkReleaseBuilds = false }
    signingConfigs {
        create("release") {
            if (releaseStorePath != null && file(releaseStorePath).exists()) {
                storeFile = file(releaseStorePath)
                storePassword = signingValue("omniapp.releaseStorePassword", "OMNIAPP_RELEASE_STORE_PASSWORD")
                keyAlias = signingValue("omniapp.releaseKeyAlias", "OMNIAPP_RELEASE_KEY_ALIAS") ?: "omniapp"
                keyPassword = signingValue("omniapp.releaseKeyPassword", "OMNIAPP_RELEASE_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            if (releaseStorePath != null && file(releaseStorePath).exists()) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}
