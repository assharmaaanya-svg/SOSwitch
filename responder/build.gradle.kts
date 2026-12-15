import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

// firebase settings come from local.properties, which git ignores, so no google-services.json
// is ever committed. without them the app builds but stays disconnected and logs that
//
//   soswitch.firebase.projectId=...
//   soswitch.firebase.appId=...
//   soswitch.firebase.apiKey=...
//   soswitch.firebase.senderId=...
val local = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun firebase(key: String): String = "\"" + (local.getProperty("soswitch.firebase.$key") ?: "") + "\""

android {
    namespace = "com.soswitch.responder"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.soswitch.responder"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        buildConfigField("String", "FIREBASE_PROJECT_ID", firebase("projectId"))
        buildConfigField("String", "FIREBASE_APP_ID", firebase("appId"))
        buildConfigField("String", "FIREBASE_API_KEY", firebase("apiKey"))
        buildConfigField("String", "FIREBASE_SENDER_ID", firebase("senderId"))
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    implementation(libs.firebase.functions)
    implementation(libs.firebase.auth)
    implementation(libs.androidx.work.runtime)
    testImplementation(libs.junit)
}
