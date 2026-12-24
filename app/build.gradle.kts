import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Release signing comes only from the user's existing keystore properties (Gradle reads them
// from ~/.gradle/gradle.properties), shared with the already installed Teclado Blood app.
val releaseStoreFile = providers.gradleProperty("claviaturaStoreFile")
val releaseStorePassword = providers.gradleProperty("claviaturaStorePassword")
val releaseKeyAlias = providers.gradleProperty("claviaturaKeyAlias")
val releaseKeyPassword = providers.gradleProperty("claviaturaKeyPassword")

android {
    namespace = "primigenum.blood.keyboard"
    compileSdk = 35
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "primigenum.blood.keyboard"
        minSdk = 28
        targetSdk = 35
        versionCode = 11
        versionName = "0.1.10-blood"
    }

    val releaseKeystore = releaseStoreFile.orNull?.let { path ->
        File(path).let { if (it.isAbsolute) it else rootProject.file(path) }
    }?.takeIf { it.isFile }
    signingConfigs {
        getByName("debug") {
            enableV2Signing = true
            enableV3Signing = true
        }
        if (releaseKeystore != null && releaseStorePassword.isPresent &&
            releaseKeyAlias.isPresent && releaseKeyPassword.isPresent
        ) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = releaseStorePassword.get()
                keyAlias = releaseKeyAlias.get()
                keyPassword = releaseKeyPassword.get()
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            vcsInfo.include = false
            isMinifyEnabled = true
            isShrinkResources = true
            // Phones are arm64-only; debug builds keep other ABIs for emulators.
            ndk { abiFilters += "arm64-v8a" }
            signingConfig = signingConfigs.findByName("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    packaging {
        jniLibs {
            // Ship the K3 engine and the JNI shim byte-for-byte as built and pre-stripped.
            keepDebugSymbols += "**/libteclado_blood.so"
            keepDebugSymbols += "**/libblood_jni.so"
        }
    }

    applicationVariants.all {
        val variant = this
        outputs.all {
            val output = this as com.android.build.gradle.internal.api.BaseVariantOutputImpl
            output.outputFileName = if (variant.buildType.name == "release") {
                "bloodboard-${variant.versionName}.apk"
            } else {
                "bloodboard-${variant.versionName}-${variant.buildType.name}.apk"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

// Fail before anything is compiled when release signing is missing, instead of shipping an
// unsigned or debug-signed APK.
val checkReleaseSigning by tasks.registering {
    group = "verification"
    description = "Fails when the release signing properties or the keystore are missing."
    val signingProperties = listOf(
        "claviaturaStoreFile" to releaseStoreFile,
        "claviaturaStorePassword" to releaseStorePassword,
        "claviaturaKeyAlias" to releaseKeyAlias,
        "claviaturaKeyPassword" to releaseKeyPassword,
    )
    val projectDirFile = rootDir
    doLast {
        val missing = signingProperties.firstOrNull { (_, provider) -> !provider.isPresent }?.first
        if (missing != null) {
            throw GradleException(
                "Release signing is not configured: missing Gradle property '$missing'. Add " +
                    "claviaturaStoreFile, claviaturaStorePassword, claviaturaKeyAlias and " +
                    "claviaturaKeyPassword to ~/.gradle/gradle.properties."
            )
        }
        val keystore = File(signingProperties.first().second.get())
        val resolved = if (keystore.isAbsolute) keystore else File(projectDirFile, keystore.path)
        if (!resolved.isFile) {
            throw GradleException("Release signing keystore not found: ${resolved.path} (claviaturaStoreFile).")
        }
    }
}

tasks.matching { it.name == "preReleaseBuild" || it.name == "packageRelease" || it.name == "bundleRelease" }
    .configureEach { dependsOn(checkReleaseSigning) }

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
