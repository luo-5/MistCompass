import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties()
if (keystorePropsFile.exists()) {
    keystorePropsFile.inputStream().use { keystoreProps.load(it) }
}

android {
    namespace = "io.github.luo5.mistcompass"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.luo5.mistcompass"
        minSdk = 29
        targetSdk = 35
        versionCode = 3
        versionName = "0.0.3"
        resourceConfigurations += listOf("zh", "en")
    }

    signingConfigs {
        val storeFilePath = keystoreProps.getProperty("storeFile")
            ?: System.getenv("MISTCOMPASS_STORE_FILE")
        val storePasswordVal = keystoreProps.getProperty("storePassword")
            ?: System.getenv("MISTCOMPASS_STORE_PASSWORD")
        val keyAliasVal = keystoreProps.getProperty("keyAlias")
            ?: System.getenv("MISTCOMPASS_KEY_ALIAS")
        val keyPasswordVal = keystoreProps.getProperty("keyPassword")
            ?: System.getenv("MISTCOMPASS_KEY_PASSWORD")

        if (!storeFilePath.isNullOrBlank() &&
            !storePasswordVal.isNullOrBlank() &&
            !keyAliasVal.isNullOrBlank() &&
            !keyPasswordVal.isNullOrBlank()
        ) {
            create("release") {
                storeFile = file(storeFilePath)
                storePassword = storePasswordVal
                keyAlias = keyAliasVal
                keyPassword = keyPasswordVal
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("release")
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
        viewBinding = true
        buildConfig = true
    }
}

dependencies {
    compileOnly("de.robv.android.xposed:api:82")

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("com.vaadin.external.google:android-json:0.0.20131108.vaadin1")
}

// Give zh-CN an explicit resource match even when English is the next system locale.
// Keep the default Chinese strings as the single source for both configurations.
abstract class GenerateChineseResources : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val strings: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        strings.get().asFile.copyTo(outputDir.file("values-zh/strings.xml").get().asFile, overwrite = true)
    }
}

androidComponents.onVariants { variant ->
    val generate = tasks.register<GenerateChineseResources>("generate${variant.name.replaceFirstChar { it.uppercase() }}ChineseResources") {
        strings.set(layout.projectDirectory.file("src/main/res/values/strings.xml"))
        outputDir.set(layout.buildDirectory.dir("generated/chineseRes/${variant.name}"))
    }
    variant.sources.res?.addGeneratedSourceDirectory(generate, GenerateChineseResources::outputDir)
}
