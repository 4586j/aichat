import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) {
        file.inputStream().use(::load)
    }
}

fun readBuildProp(key: String, default: String = ""): String =
    (System.getenv(key)?.takeIf { it.isNotBlank() }
        ?: localProps.getProperty(key)?.takeIf { it.isNotBlank() }
        ?: default).trim()

fun quoteBuildConfig(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

val releaseStoreFilePath = readBuildProp("QIYI_STORE_FILE")
val releaseStorePassword = readBuildProp("QIYI_STORE_PASSWORD")
val releaseKeyAlias = readBuildProp("QIYI_KEY_ALIAS")
val releaseKeyPassword = readBuildProp("QIYI_KEY_PASSWORD")
val requireReleaseSigning = readBuildProp("QIYI_REQUIRE_RELEASE_SIGNING").equals("true", ignoreCase = true)
val hasReleaseSigning = releaseStoreFilePath.isNotEmpty() &&
    releaseStorePassword.isNotEmpty() &&
    releaseKeyAlias.isNotEmpty() &&
    releaseKeyPassword.isNotEmpty() &&
    file(releaseStoreFilePath).isFile

if (requireReleaseSigning && !hasReleaseSigning) {
    throw GradleException(
        "QIYI_REQUIRE_RELEASE_SIGNING=true, but release signing properties " +
            "(QIYI_STORE_FILE, QIYI_STORE_PASSWORD, QIYI_KEY_ALIAS, QIYI_KEY_PASSWORD) are missing or keystore file does not exist."
    )
}

val updateBaseUrl = readBuildProp("QIYI_UPDATE_BASE_URL").trimEnd('/')
val standardUpdateManifestUrl = readBuildProp(
    "QIYI_UPDATE_STANDARD_MANIFEST_URL",
    if (updateBaseUrl.isNotEmpty()) "$updateBaseUrl/standard/latest.json" else ""
)
val vaultUpdateManifestUrl = readBuildProp(
    "QIYI_UPDATE_VAULT_MANIFEST_URL",
    if (updateBaseUrl.isNotEmpty()) "$updateBaseUrl/vault/latest.json" else ""
)
val vaultUpdateToken = readBuildProp("QIYI_UPDATE_VAULT_TOKEN")

android {
    namespace = "com.qiyi.companion"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.qiyi.companion"
        minSdk = 26
        targetSdk = 35
        versionCode = 29
        versionName = "1.9.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        resourceConfigurations += listOf("zh", "zh-rCN", "en")
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFilePath)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    flavorDimensions += "edition"
    productFlavors {
        create("standard") {
            dimension = "edition"
            buildConfigField("String", "UPDATE_CHANNEL", quoteBuildConfig("standard"))
            buildConfigField("String", "DEFAULT_UPDATE_MANIFEST_URL", quoteBuildConfig(standardUpdateManifestUrl))
            buildConfigField("String", "DEFAULT_UPDATE_TOKEN", quoteBuildConfig(""))
        }
        create("companionVault") {
            dimension = "edition"
            applicationIdSuffix = ".vault"
            versionNameSuffix = "-vault"
            buildConfigField("String", "UPDATE_CHANNEL", quoteBuildConfig("companionVault"))
            buildConfigField("String", "DEFAULT_UPDATE_MANIFEST_URL", quoteBuildConfig(vaultUpdateManifestUrl))
            buildConfigField("String", "DEFAULT_UPDATE_TOKEN", quoteBuildConfig(vaultUpdateToken))
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                logger.warn("WARNING: Release signing is not configured; falling back to debug keystore. Do not distribute debug-signed APKs for in-app updates.")
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.04.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.8.9")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")

    implementation("androidx.room:room-runtime:2.7.1")
    implementation("androidx.room:room-ktx:2.7.1")
    ksp("androidx.room:room-compiler:2.7.1")

    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.github.mwiede:jsch:0.2.21")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.1")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("io.kotest:kotest-property:5.9.1")
}
