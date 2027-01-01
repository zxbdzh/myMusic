import com.android.build.api.variant.FilterConfiguration
import com.android.build.api.variant.VariantOutputConfiguration
import java.io.FileInputStream
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.baselineprofile)
}

val keystorePropertiesFile = rootProject.file("signing.properties")
val keystoreProperties = Properties()
if (keystorePropertiesFile.exists()) {
    keystoreProperties.load(FileInputStream(keystorePropertiesFile))
}

val localKeystore = rootProject.file("keystore.jks")
val userKeystore = project.file(
    System.getenv("KEYSTORE") ?: keystoreProperties.getProperty("storeFile")
        ?: "keystore.jks"
)
val hasReleaseKeystore = userKeystore.exists() || localKeystore.exists()

// 安装包命名：软件名+版本号（与 myDV 一致）。
// fork 用自己的语义化版本号（1.1.x），每次发版手动递增最后一位；Android 只按 versionCode
// 判断能否升级，versionName 仅用于展示和文件名，所以不必跟官方 1.1 保持一致。
val appVersionName = "1.1.47"

// 更新源仓库（owner/name），构建期写进 BuildConfig.UPDATE_REPOSITORY。
// 官方包跟随上游发布；共存包的包名与签名都是自建的，只能从 fork 自己的 Releases 更新，
// 否则会去装签名对不上的官方包。两个 URL 由同一个仓库名推导，不各自硬编码。
val UPSTREAM_REPOSITORY = "mytv-android/myMusic"
val FORK_REPOSITORY = "zxbdzh/myMusic"

// Robolectric 默认在测试运行时临时从 Maven Central 下载 android-all-instrumented 沙箱 jar，
// CI 偶发下载失败会让整批 Robolectric 用例挂在 classMethod 阶段。改为 Gradle 解析并缓存，
// 测试时走离线目录，版本与测试 @Config 用到的 SDK（23、31、34，以及默认回落的 36）对齐。
val robolectricSdkDir = layout.buildDirectory.dir("robolectric-sdk")
val collectRobolectricSdk = tasks.register<Sync>("collectRobolectricSdk") {
    // 每个 SDK 一个独立 configuration，否则 Gradle 会把同模块不同版本解析成最高版本
    listOf(
        "6.0.1_r3-robolectric-r1-i7",
        "12-robolectric-7732740-i7",
        "14-robolectric-10818077-i7",
        "16-robolectric-13921718-i7",
    ).forEach { version ->
        from(
            configurations.detachedConfiguration(
                dependencies.create("org.robolectric:android-all-instrumented:$version")
            )
        )
    }
    into(robolectricSdkDir)
}

android {
    namespace = "com.github.mytv.music"
    compileSdk = libs.versions.compileSdk.get().toInt()
    // 与 compileSdk / targetSdk 对齐，本地和 CI（.github/workflows/build.yml）用同一套
    buildToolsVersion = libs.versions.buildTools.get()

    testOptions {
        unitTests.all { test ->
            // NetworkSecurityConfigTest 直接读 res/xml 下的原文，而资源目录默认不算单元测试的输入，
            // 改了配置测试却不重跑、拿旧结果骗人；显式声明后才跟随增量
            test.inputs.dir("src/main/res/xml")
            test.dependsOn(collectRobolectricSdk)
            test.systemProperty("robolectric.offline", "true")
            test.systemProperty(
                "robolectric.dependency.dir",
                robolectricSdkDir.get().asFile.absolutePath,
            )
        }
    }

    defaultConfig {
        applicationId = "com.mytv.mymusic"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = (System.getenv("VERSION_CODE") ?: "1").toInt()
        versionName = appVersionName
        // 更新源仓库（owner/name）。官方包默认跟随官方 Releases；
        // 共存包由 fork 自己发版，在 buildTypes.release 里与 applicationIdSuffix 一起换成 fork。
        buildConfigField("String", "UPDATE_REPOSITORY", "\"$UPSTREAM_REPOSITORY\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
        ndk.abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
    }

    // 全量包沿用旧 applicationId，保证老用户能继续覆盖更新；分 ABI 包是独立应用。
    flavorDimensions += "distribution"
    productFlavors {
        create("full") {
            dimension = "distribution"
            applicationId = "com.mytv.mymusic"
        }
        create("split") {
            dimension = "distribution"
            applicationId = "com.github.mytv.music"
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
            isUniversalApk = true
        }
    }

    // 自用组件是独立进程，需要系统把它解包进只读的 nativeLibraryDir。
    if (file(".fanqie/assets/fanqie.js").isFile) {
        sourceSets.getByName("full") {
            assets.srcDir(".fanqie/assets")
            jniLibs.srcDir(".fanqie/jniLibs")
        }
        packaging.jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/libfanqie.so"
        }
    }
    signingConfigs {
        create("release") {
            storeFile = if (userKeystore.exists()) userKeystore else localKeystore
            storePassword = System.getenv("KEYSTORE_PASSWORD")
                ?: keystoreProperties.getProperty("storePassword")
            keyAlias = System.getenv("KEY_ALIAS") ?: keystoreProperties.getProperty("keyAlias")
            keyPassword = System.getenv("KEY_PASSWORD") ?: keystoreProperties.getProperty("keyPassword")
        }
    }

    buildTypes {
        debug {
            // 设备测试不覆盖已安装的正式包。
            if (providers.gradleProperty("fanqieProbe").isPresent) applicationIdSuffix = ".listeningtest"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasReleaseKeystore) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            // 官方包用的是维护者私钥，任何人拿到官方 APK 也签不出同一个证书。
            // 想保留官方更新又装自编译包，只能换 applicationId 让两个应用共存。
            System.getenv("APP_ID_SUFFIX")?.takeIf { it.isNotBlank() }?.let {
                applicationIdSuffix = it
                // 共存包的更新检查与下载页必须指向 fork：官方 Releases 里的包签名与本包不同，
                // 装上去只会被系统拒绝。构建期固定，运行时不做包名推断。
                buildConfigField("String", "UPDATE_REPOSITORY", "\"$FORK_REPOSITORY\"")
            }
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
            // Expressive 组件在 alpha25 仍是实验性 API，统一在模块层 opt-in
            freeCompilerArgs.addAll(
                "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
                "-opt-in=androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
            )
        }
    }
    buildFeatures {
        compose = true
        // 更新源仓库名在构建期确定，见 UPDATE_REPOSITORY
        buildConfig = true
    }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

// 全量 flavor 只输出通用 APK；分 ABI flavor 只输出四个单 ABI APK。
androidComponents {
    onVariants { variant ->
        val fullVariant = variant.productFlavors.any { it.second == "full" }
        variant.outputs.forEach { output ->
            val abi = output.filters
                .firstOrNull { it.filterType == FilterConfiguration.FilterType.ABI }
                ?.identifier
            val keepOutput = if (fullVariant) {
                output.outputType == VariantOutputConfiguration.OutputType.UNIVERSAL
            } else {
                output.outputType == VariantOutputConfiguration.OutputType.ONE_OF_MANY
            }
            output.enabled.set(keepOutput)
            if (keepOutput) {
                val abiSuffix = abi?.let { "-$it" }.orEmpty()
                output.outputFileName.set("myMusic-$appVersionName$abiSuffix.apk")
            }
        }
    }
}

// 共存包固定落在 app/build/outputs/release，避免和普通包的 apk/release 混在一起。
// 包名由 APP_ID_SUFFIX 决定；任务执行前校验，避免把普通包改名当共存包发出去。
tasks.register<Copy>("assembleCoexistRelease") {
    group = "build"
    description = "Build the coexist APK into app/build/outputs/release"
    // 官方现在按 full / split 两个 flavor 出包；共存包只要 full 的通用 APK。
    dependsOn("assembleFullRelease")
    from(layout.buildDirectory.file("outputs/apk/full/release/myMusic-$appVersionName.apk"))
    into(layout.buildDirectory.dir("outputs/release"))
    rename { "myMusic-$appVersionName-coexist.apk" }
}

gradle.taskGraph.whenReady {
    if (allTasks.any { it.name == "assembleCoexistRelease" } &&
        System.getenv("APP_ID_SUFFIX").isNullOrBlank()
    ) {
        throw GradleException("共存包需要 APP_ID_SUFFIX=.coexist，当前未设置")
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    // 固定 alpha25：传递依赖可能把 material3 拉到要求 minSdk 24 的版本
    implementation(libs.androidx.compose.material3) { version { strictly(libs.versions.material3Expressive.get()) } }
    implementation(libs.androidx.compose.window.size)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.markdown.renderer.m3)
    implementation(libs.material.kolor)
    implementation(libs.material.kolor.palette)
    implementation(libs.androidx.media3.common)
    // music.op.wiki 的音频要绕过证书校验，OkHttp 数据源是按域名接进播放器的那一层
    implementation(libs.androidx.media3.datasource.okhttp)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.exoplayer.dash)
    implementation(libs.androidx.media3.session)
    implementation(libs.lyricon.provider)
    implementation(libs.lyricon.subscriber)
    // SuperLyricApi 4.0 的 AAR 要求 Android 8.0；应用仍支持 6.0，低版本由 Manifest + 运行时判断禁用。
    implementation(libs.superlyric.api)
    // 内嵌 libFLAC：系统解码器吃不下 24 位无损（酷我），FLAC 统一走这个扩展
    implementation(project(":lib-decoder-flac"))
    implementation(project(":lib-separation"))
    // 内嵌 Monkey's Audio（APE）解码器：系统、Media3 都没有 APE
    implementation(project(":lib-decoder-ape"))
    // FFmpeg 音频软解兜底：DTS/TrueHD/ALAC 等平台不保证支持的编码
    implementation(project(":lib-decoder-ffmpeg"))
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.okhttp)
    implementation(libs.nanohttpd)
    // 落雪自定义音源：与官方移动版相同的 QuickJS 脚本环境 + 执行中断
    implementation(libs.quickjs.android)
    implementation(project(":lib-runtime-lx"))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.work.runtime.ktx)
    // 桌面小组件；Glance 本身就依赖 WorkManager，不额外引入
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.window)
    // 安装 Baseline Profile；profileinstaller 也是 Compose 的传递依赖，这里显式声明以固定版本
    implementation(libs.androidx.profileinstaller)
    baselineProfile(project(":baselineprofile"))
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.tooling.preview)
    testImplementation(libs.junit)
    // 仅 JVM 测试模拟真实服务撤权和销毁时序；不进入应用包体。
    testImplementation(libs.robolectric)
    // 界面测试：点击、滚动、输入后等重组完成再断言
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    // WebDAV 客户端 / 同步位置的测试用它模拟服务器（PROPFIND、条件写入、412）
    testImplementation(libs.okhttp.mockwebserver)
    // 证书钉住的测试在测试里现生成自签名证书和根证书
    testImplementation(libs.okhttp.tls)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.window.testing)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
