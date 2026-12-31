plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.awp.mobile"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.awp.mobile"
        minSdk = 26
        targetSdk = 35
        versionCode = 13
        versionName = "0.2.11"
    }

    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("AWP_KEYSTORE_PATH")
            val storePass = System.getenv("AWP_KEYSTORE_PASSWORD")
            val alias = System.getenv("AWP_KEY_ALIAS")
            val keyPass = System.getenv("AWP_KEY_PASSWORD")
            if (!keystorePath.isNullOrBlank() &&
                !storePass.isNullOrBlank() &&
                !alias.isNullOrBlank() &&
                !keyPass.isNullOrBlank()
            ) {
                storeFile = file(keystorePath)
                storePassword = storePass
                keyAlias = alias
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            val releaseSigning = signingConfigs.getByName("release")
            if (releaseSigning.storeFile != null) {
                signingConfig = releaseSigning
            }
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
    }

    lint {
        abortOnError = false
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/INDEX.LIST",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/io.netty.versions.properties",
                "META-INF/versions/**",
            )
        }
    }

    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/awpLicenses"))
}

val copyLegalNoticesToAssets by tasks.registering(Copy::class) {
    from(rootProject.layout.projectDirectory.file("LICENSE"))
    from(rootProject.layout.projectDirectory.file("LICENSES/LGPL-2.1.txt"))
    from(rootProject.layout.projectDirectory.file("THIRD_PARTY_NOTICES.md"))
    from(rootProject.layout.projectDirectory.file("DISCLAIMER.md"))
    into(layout.buildDirectory.dir("generated/awpLicenses/licenses"))
}

tasks.named("preBuild").configure {
    dependsOn(copyLegalNoticesToAssets)
}

tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Assets") }.configureEach {
    dependsOn(copyLegalNoticesToAssets)
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-jdk8:1.9.0")
    implementation("org.lz4:lz4-java:1.8.0")

    // Stage 2: Standalone Steam CM client + animated GIF preview loader + Valve Zstd chunks
    implementation("in.dragonbra:javasteam:1.6.0")
    implementation("com.google.protobuf:protobuf-java:4.29.2")
    implementation("org.bouncycastle:bcprov-jdk18on:1.80")
    implementation("com.github.luben:zstd-jni:1.5.6-8@aar")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-gif:2.7.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("com.github.luben:zstd-jni:1.5.6-8")
}
