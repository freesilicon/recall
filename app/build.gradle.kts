import org.gradle.api.GradleException

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val freeschedAar = layout.projectDirectory.file("libs/freesched-android.aar")

val ensureFreeSchedAar by tasks.registering(Exec::class) {
    onlyIf { !freeschedAar.asFile.exists() }
    workingDir = rootProject.projectDir
    commandLine("bash", "scripts/build-freesched-aar.sh")
}

val exportInt8Models by tasks.registering(Exec::class) {
    workingDir = rootProject.projectDir
    commandLine("python3", "scripts/export-int8-models.py")
    inputs.file(rootProject.file("scripts/export-int8-models.py"))
    outputs.files(
        rootProject.file("models_pack/src/main/assets/recall_models/dual_tower_int8.rcl1"),
        rootProject.file("models_pack/src/main/assets/recall_models/ocr_glyphs_int8.rcl1"),
    )
}

val fetchMobileClipOnnx by tasks.registering(Exec::class) {
    workingDir = rootProject.projectDir
    commandLine("bash", "scripts/fetch-mobileclip-onnx.sh")
    inputs.file(rootProject.file("scripts/fetch-mobileclip-onnx.sh"))
    outputs.files(
        rootProject.file("models_pack/src/main/assets/recall_models/mobileclip_s0_vision_fp32.onnx"),
        rootProject.file("models_pack/src/main/assets/recall_models/mobileclip_s0_text_int8.onnx"),
        rootProject.file("models_pack/src/main/assets/recall_models/mobileclip_s0_tokenizer.json"),
        rootProject.file("models_pack/src/main/assets/recall_models/ppocr_en_det.onnx"),
        rootProject.file("models_pack/src/main/assets/recall_models/ppocr_en_rec.onnx"),
        rootProject.file("models_pack/src/main/assets/recall_models/ppocr_en_dict.txt"),
    )
}

android {
    namespace = "org.freesilicon.recall"
    compileSdk = 35
    assetPacks += listOf(":models_pack")

    sourceSets {
        getByName("debug") {
            resources.srcDir(rootProject.file("models_pack/src/main/assets"))
        }
        getByName("test") {
            resources.srcDir(rootProject.file("models_pack/src/main/assets"))
        }
    }

    defaultConfig {
        applicationId = "org.freesilicon.recall"
        minSdk = 31
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"

        ndk {
            abiFilters += "arm64-v8a"
        }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        debug {
            isMinifyEnabled = false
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

    androidResources {
        noCompress += listOf("onnx", "rcl1")
    }

    // 16 KiB page alignment: keep .so uncompressed and page-aligned in APK/AAB.
    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

tasks.named("preBuild").configure {
    dependsOn(ensureFreeSchedAar, exportInt8Models, fetchMobileClipOnnx)
}
tasks.matching { it.name.contains("AssetPack", ignoreCase = true) }.configureEach {
    dependsOn(exportInt8Models, fetchMobileClipOnnx)
}

// Fail build if any unexpected uses-permission slips into the merged debug/release manifest.
afterEvaluate {
    val forbiddenPermissions = setOf(
        "android.permission.INTERNET",
        "android.permission.ACCESS_NETWORK_STATE",
        "android.permission.ACCESS_WIFI_STATE",
        "android.permission.READ_MEDIA_IMAGES",
        "android.permission.READ_EXTERNAL_STORAGE",
        "android.permission.WRITE_EXTERNAL_STORAGE",
        "android.permission.MANAGE_EXTERNAL_STORAGE",
        "android.permission.BIND_ACCESSIBILITY_SERVICE",
        "android.permission.QUERY_ALL_PACKAGES",
    )
    tasks.configureEach {
        if (name.startsWith("process") && name.endsWith("MainManifest")) {
            doLast {
                val manifestFile = outputs.files.files
                    .flatMap { it.walkTopDown().toList() }
                    .firstOrNull { it.name == "AndroidManifest.xml" }
                    ?: return@doLast
                val xml = manifestFile.readText()
                val matches = Regex("""<uses-permission[^>]*android:name="([^"]+)"""")
                    .findAll(xml)
                    .map { it.groupValues[1] }
                    .toList()
                val blocked = matches.filter {
                    it in forbiddenPermissions || !it.endsWith(".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
                }
                if (blocked.isNotEmpty()) {
                    throw GradleException(
                        "Recall zero-permission policy violated in ${manifestFile.path}: $blocked"
                    )
                }
            }
        }
    }
}

dependencies {
    implementation(files("libs/freesched-android.aar"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.exifinterface)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.onnxruntime.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
}
