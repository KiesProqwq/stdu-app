import java.io.StringReader
import java.util.Properties
import javax.inject.Inject
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

val waterProperties = Properties().apply {
    providers.fileContents(rootProject.layout.projectDirectory.file("water.properties"))
        .asText.orNull?.let { load(StringReader(it)) }
}
fun waterConfig(name: String): String = "\"" +
    (waterProperties.getProperty(name) ?: "").replace("\\", "\\\\").replace("\"", "\\\"") + "\""

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// 从仓库原文生成应用内许可，通过 AGP 9 Variant API 挂载，保持 assets 读取路径不变并兼容配置缓存。
@CacheableTask
abstract class SyncLicenseAssetsTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val licenseFile: RegularFileProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val noticesFiles: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val fileSystemOperations: FileSystemOperations

    @TaskAction
    fun sync() {
        fileSystemOperations.sync {
            from(licenseFile) { rename { "LICENSE.txt" } }
            from(noticesFiles.files.filter { it.exists() }) { rename { "THIRD_PARTY_NOTICES.txt" } }
            into(outputDir)
        }
    }
}

val licenseSrc = rootProject.layout.projectDirectory.file("LICENSE")
val noticesSrc = rootProject.layout.projectDirectory.file("docs/THIRD_PARTY_NOTICES.md")
androidComponents {
    onVariants { variant ->
        val taskName = "sync${variant.name.replaceFirstChar(Char::uppercase)}LicenseAssets"
        val taskProvider = tasks.register<SyncLicenseAssetsTask>(taskName) {
            licenseFile.set(licenseSrc)
            noticesFiles.from(noticesSrc)
        }
        variant.sources.assets?.addGeneratedSourceDirectory(
            taskProvider,
            SyncLicenseAssetsTask::outputDir
        )
    }
}

android {
    namespace = "top.kiespro.stdu"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "top.kiespro.stdu"
        minSdk = 26
        targetSdk = 36
        versionCode = 13
        versionName = "1.2.1"
        buildConfigField("String", "WATER_API_GATEWAY", waterConfig("API_GATEWAY"))
        buildConfigField("String", "WATER_API_CID", waterConfig("API_CID"))
    }

    androidResources {
        localeFilters += listOf("zh", "zh-rCN", "en")
    }

    packaging {
        jniLibs {
            // 直发 APK 场景启用原生库压缩，可将 ML Kit libbarhopper_v3.so 由 ~4.7 MB 压至 ~2.0 MB
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf(
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json",
                "kotlin/**/*.kotlin_builtins",
                "/*.properties",
                "META-INF/*.version",
                "META-INF/androidx.*.version",
                "META-INF/com.google.*",
                "META-INF/androidx/**/LICENSE.txt",
                "META-INF/version-control-info.textproto",
            )
        }
    }

    // 签名：从 keystore.properties 读取密钥库路径与凭据。
    // 未提供密钥时生成未签名 release，绝不使用调试签名冒充正式发布。
    signingConfigs {
        create("release") {
            val propsPath = providers.gradleProperty("releaseSigningProperties")
                .getOrElse("keystore.properties")
            val propsText = providers.fileContents(
                rootProject.layout.projectDirectory.file(propsPath)
            ).asText.orNull
            val props = Properties().apply {
                if (propsText != null) load(StringReader(propsText))
            }
            val sf = props.getProperty("storeFile")?.let { p -> rootProject.file(p) }
            if (sf != null && sf.exists()) {
                storeFile = sf
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            } else {
                logger.lifecycle("未找到 release 密钥库，将生成未签名 release 包")
            }
        }
    }

    buildTypes {
        val releaseSigning = signingConfigs.getByName("release").takeIf { it.storeFile != null }
        debug {
            ndk {
                abiFilters += listOf("arm64-v8a", "x86_64")
            }
            if (releaseSigning != null) {
                signingConfig = releaseSigning
            }
        }
        release {
            ndk {
                // 教务同步已改用纯 Kotlin + OkHttp，正式包仅保留 arm64-v8a 以减小安装包体积。
                abiFilters += listOf("arm64-v8a")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            // 私有签名凭据只从本机文件读取。
            if (releaseSigning != null) {
                signingConfig = releaseSigning
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        create("demo") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".demo"
            matchingFallbacks += listOf("debug")
            buildConfigField("String", "WATER_API_GATEWAY", "\"\"")
            buildConfigField("String", "WATER_API_CID", "\"\"")
        }
    }

    // 注：ABI 分包（splits.abi）与 defaultConfig.ndk.abiFilters 互斥，不能并存。
    // 这里走更直接的"按 buildType 选 ABI"路线：debug 双 ABI，release 只 arm64-v8a。
    // 如果日后需要给模拟器出 release，把上面 defaultConfig.ndk 改成 isRelease 时仍含两个 ABI，
    // 并解除这行注释启用 splits + androidComponents 的 versionCode 偏移。

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.profileinstaller)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)

    // 液态玻璃：SDF 折射 + 色散 + 高光（参考 QWEA0/Liquid-Glass-Android，其 Compose 版为 Kyant0/backdrop）
    implementation(libs.backdrop)
    implementation(libs.kyant.shapes)

    // 网络与序列化
    implementation(libs.okhttp)
    implementation(libs.jsoup)
    implementation(libs.kotlinx.serialization.json)

    // 高灵敏度扫码（CameraX + ML Kit Bundled Barhopper，离线免 GMS，支持自动变焦与相册识图）
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.mlkit.barcode.scanning)
    implementation(libs.zxing.core)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.json.test)
}
