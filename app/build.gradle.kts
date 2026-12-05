plugins {
    id("com.android.application")
}

android {
    namespace = "cz.pnote"
    compileSdk = 36

    defaultConfig {
        applicationId = "cz.pnote"
        minSdk = 26
        targetSdk = 36
        versionCode = 7
        versionName = "1.6"
    }

    // Podpisový klíč keystore/pnote.jks je v repu zašifrovaný heslem.
    // Heslo: GitHub secret PNOTE_KEYSTORE_PASSWORD (Actions), lokálně soubor keystore/password.txt (není v gitu).
    // Bez hesla se debug podepíše výchozím debug klíčem a release zůstane nepodepsaný.
    val ksPassword: String? = System.getenv("PNOTE_KEYSTORE_PASSWORD")?.trim()?.takeIf { it.isNotEmpty() }
        ?: rootProject.file("keystore/password.txt").takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
    val ksFile = rootProject.file("keystore/pnote.jks")

    signingConfigs {
        if (ksPassword != null && ksFile.isFile) {
            create("pnote") {
                storeFile = ksFile
                storePassword = ksPassword
                keyAlias = "pnote"
                keyPassword = ksPassword
            }
        }
    }

    buildTypes {
        debug {
            signingConfigs.findByName("pnote")?.let { signingConfig = it }
        }
        release {
            isMinifyEnabled = false
            signingConfigs.findByName("pnote")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
