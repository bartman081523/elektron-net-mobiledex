import javax.inject.Inject
import org.gradle.process.ExecOperations
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val shippedLocales = file("shipped-locales.txt").readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
val designDir = rootProject.file("design")
val mobileVersion = file("mobile-version.txt").readText().trim()

abstract class GenThemeTask @Inject constructor(private val execOps: ExecOperations) : DefaultTask() {
    @get:InputFile
    abstract val palettes: RegularFileProperty

    @get:InputFile
    abstract val script: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        execOps.exec {
            commandLine("python3", "-I", script.get().asFile.path, "--palettes", palettes.get().asFile.path, "--out", outputDir.get().asFile.path)
        }
    }
}

android {
    namespace = "org.elektronnet.mobile"
    compileSdk = 36

    defaultConfig {
        minSdk = 28
        targetSdk = 36
        versionCode = (findProperty("appVersionCode") as String?)?.toInt() ?: 1
        versionName = (findProperty("appVersionName") as String?) ?: "0.0.0-m$mobileVersion-dev"
        buildConfigField("String", "MOBILE_VERSION", "\"$mobileVersion\"")
        buildConfigField("String", "NODE_VERSION", "\"${(findProperty("appNodeVersion") as String?) ?: "dev"}\"")
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    androidResources {
        localeFilters += shippedLocales.map { it.replace(Regex("^([a-z]+)-([A-Z]+)$"), "$1-r$2") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    flavorDimensions += "chain"
    productFlavors {
        create("mainnet") {
            dimension = "chain"
            applicationId = "org.elektronnet.mobiledex"
            resValue("string", "app_name", "Elektron DEX")
            manifestPlaceholders["uriScheme"] = "elek"
            buildConfigField("String", "CHAIN", "\"main\"")
            buildConfigField("String", "NODE_CHAIN_ARG", "\"\"")
            buildConfigField("String", "DATADIR_NAME", "\"node\"")
            buildConfigField("String", "BECH32_HRP", "\"be\"")
            buildConfigField("int", "P2P_PORT", "8333")
            buildConfigField("int", "RPC_PORT", "8332")
            buildConfigField("String", "DEFAULT_THEME", "\"teal\"")
            buildConfigField("boolean", "IS_TESTNET", "false")
            buildConfigField("String", "DEFAULT_WALLET", "\"elektron\"")
            // both flavors run on one phone, so the engines must not share a port
            buildConfigField("int", "KDF_RPC_PORT", "7825")
        }
        create("tnet") {
            dimension = "chain"
            applicationId = "org.elektronnet.mobiledextestnet"
            resValue("string", "app_name", "Elektron DEX (T)")
            manifestPlaceholders["uriScheme"] = "elektest"
            buildConfigField("String", "CHAIN", "\"testnet\"")
            // Testnet3 stopped producing blocks in November 2026; Testnet4 is the live one
            buildConfigField("String", "NODE_CHAIN_ARG", "\"-testnet4\"")
            // a fresh data directory: the old testnet3 chain, its headers and its wallet stay untouched in files/node-testnet
            buildConfigField("String", "DATADIR_NAME", "\"node-testnet4\"")
            // HRP matches the bundled node v4.0.7 from our fork, which derives tbe1... on Testnet4
            // (see doc-elektron/guideline-distribution-and-signing.md)
            buildConfigField("String", "BECH32_HRP", "\"tbe\"")
            buildConfigField("int", "P2P_PORT", "48333")
            buildConfigField("int", "RPC_PORT", "48332")
            buildConfigField("String", "DEFAULT_THEME", "\"red\"")
            buildConfigField("boolean", "IS_TESTNET", "true")
            // the same default wallet name as the mainnet flavor and the wallet line:
            // the testnet already shows in appId, datadir and ports, not in the name
            buildConfigField("String", "DEFAULT_WALLET", "\"elektron\"")
            buildConfigField("int", "KDF_RPC_PORT", "7823")
        }
    }

    signingConfigs {
        create("test") {
            storeFile = file("test-signing/elektron-test.jks")
            storePassword = "elektrontest"
            keyAlias = "elektrontest"
            keyPassword = "elektrontest"
        }
        val keystorePath = providers.environmentVariable("ELEKTRON_KEYSTORE").orNull
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = providers.environmentVariable("ELEKTRON_KEYSTORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("ELEKTRON_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("ELEKTRON_KEY_PASSWORD").get()
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            signingConfig = signingConfigs.getByName("test")
        }
        create("nightly") {
            initWith(getByName("release"))
            applicationIdSuffix = ".nightly"
            signingConfig = signingConfigs.getByName("test")
            matchingFallbacks += "release"
        }
        release {
            // the same code and resources as the test builds (nightly copies the release type before this block runs, so it has never been minified)
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs.useLegacyPackaging = true
    }

    lint {
        error += listOf("MissingTranslation", "HardcodedText")
        abortOnError = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

val genTheme by tasks.registering(GenThemeTask::class) {
    palettes.set(designDir.resolve("palettes.json"))
    script.set(designDir.resolve("gen-theme.py"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.java?.addGeneratedSourceDirectory(genTheme, GenThemeTask::outputDir)
    }
}

val checkContrast by tasks.registering(Exec::class) {
    inputs.file(designDir.resolve("palettes.json"))
    inputs.file(designDir.resolve("check-contrast.py"))
    commandLine("python3", "-I", designDir.resolve("check-contrast.py").path)
}

val checkSplash by tasks.registering(Exec::class) {
    inputs.file(designDir.resolve("palettes.json"))
    inputs.file(rootProject.file("tools/gen-splash.py"))
    inputs.file("src/main/res/values/themes_splash.xml")
    inputs.file("src/main/res/values-v31/themes_splash.xml")
    commandLine("python3", "-I", rootProject.file("tools/gen-splash.py").path, "--check")
}

val checkLocales by tasks.registering(Exec::class) {
    inputs.dir("src/main/res")
    inputs.file("shipped-locales.txt")
    commandLine("python3", "-I", rootProject.file("tools/check-locales.py").path, rootProject.projectDir.path)
}

val checkRng by tasks.registering(Exec::class) {
    inputs.dir("src/main/java")
    commandLine("python3", "-I", rootProject.file("tools/check-rng.py").path)
}

val copyConsoleTiers by tasks.registering(Copy::class) {
    from(rootProject.file("native-build/contract/console-tiers.json"))
    into(layout.buildDirectory.dir("generated/consoleAssets"))
}

val copyChangelogAsset by tasks.registering(Copy::class) {
    from(rootProject.file("CHANGELOG.md"))
    into(layout.buildDirectory.dir("generated/docAssets/docs"))
}

android.sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/consoleAssets"))
android.sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/docAssets"))

tasks.named("preBuild") { dependsOn(checkContrast, checkLocales, checkRng, checkSplash, copyConsoleTiers, copyChangelogAsset) }

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.core)
    implementation(libs.zxing.core)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)
    debugImplementation(libs.compose.ui.tooling)
    testImplementation(libs.junit)
}
