import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    // T1（审计 P1-11）：@Serializable 编译器插件 —— EditSnapshot ⇄ JSON（EditSnapshotJson.kt）
    alias(libs.plugins.kotlin.serialization)
}

// v0.7.3：release 签名闸门的判定布尔（android{} 内赋值；声明必须在顶部 —— 顶层属性
// 初始化按声明序执行，声明在后会把赋值覆盖回 false）
var releaseSigningPresent = false


android {
    namespace = "com.hifn.pixelcake"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.hifn.pixelcake"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        // 与 GitHub Release tag 一一对应：打 v0.4.3 时同步抬这里，
        // 否则「关于」页(AboutSheet 显示 v${versionName} (${versionCode}))会与 Release 页对不上。
        // v0.6.5：审计剩余项全量清账 —— E1 属性码撞码/datatype 校验、B4 openLinear 内存预算、
        // B1 导出双全幅档位缓解、B2 笔刷蒙版网格化、M-3 Bayer 抖动、M-4 热观测、
        // D1-D5 无响应五项、A4/A5/A6 并发三项、U2/U3/U6 诚实界面、T2 BackHandler+生命周期可测化、
        // T3 横屏最小可用、T4 无障碍语义、TetherProcessor 可测化 + CE 静态闸门上线。
        // v0.6.6：用户预设库 —— 另存当前调法为自定义预设（T1 序列化解锁），
        // 编辑器应用/强度环 + 相机批量 + 系留默认参数三处复用；持久化 JSON 原子写 + 坏文件留证。
        // v0.7.0：T2 导航层完整化（sealed AppScreen + NavStack，编辑器内再导图 replaceTop 防栈叠层）
        // + 模型中心页（UI 3.0 §N，只读诊断）+ 预设导入/导出（SAF 导入 + FileProvider 分享 + id 冲突重生成）
        // + .gitmodules 去浮动 branch（P3 发布合规）。
        // v0.7.1：Q5 手动旋转 —— 会话级旋转（pristine 重推导，零累积损失）+ 导出烘焙
        // （sRGB 解码预旋转；RAW renderLinearFile 输出后旋转 + RotatedMask 装饰器映射蒙版
        // + 液化锚点逆映射）+ 顶栏旋转按钮（Material rotate-right）。
        // v0.9.5：连机会话图库化（对标正版图库页标记体系）—— 星标挑选 +
        // 筛选 chips + RAW/已拉取/已导出状态徽章。
        // v0.9.6：UI 3.1 全量落地 —— 首页/编辑器/相机/设置逐屏对齐新 token，
        // 参数滑块与玻璃卡片重做；同步修剪直方图与人脸后处理的冗余逻辑。
        // v0.9.7：联机自动精修（AutoRetouchAnalyzer/Policy + TetherProcessor）+ 全量 UI 优化 ——
        // 滑杆从零点填充并加零点/四分刻度、首页暖石墨小卡、相机页沉浸式监看（取景撑满上部 + 三分线）。
        // v0.9.8：自动修图口径订正（曝光线性光 / 置信取最高分 / 方向核对两道闸）+ 相机自动化补强
        // （TetherProcessor v2 / 全卡轮询 / RAW+JPEG 配对 / EXIF 回写 / 挑片芯片）+ 详细调试日志开关。
        // v0.10.0：差距全量修复 D–H（PR #3，v0.9.8 未含）+ 批次 I 菜单重梳
        // （AI 精修二级页 / 滤镜去三重名 / 预设分组）+ PR #4 独有项移植（PR #5：
        // 一键含六项保守修形 / 降级标注 / 相机出片 / 主题 token / 强度环 / 风格页）；
        // 模拟器走查 62 PASS，576 单测，未真机验证。
        versionCode = 37
        versionName = "0.10.0"

        // 刻意**不声明** testInstrumentationRunner（审计 M8）：本项目没有 androidTest 源集、
        // 也没有 androidx.test 依赖，裸声明是死配置 —— 一旦有人加仪器测试会因缺依赖直接红；
        // 而且仪器测试在本项目的 CI 里根本跑不了（无反无模拟器）。
        // 需要护栏的 UI 逻辑一律抽成**纯函数**走 JVM 单测：预览落点换算
        // `ui/editor/EditorScreen.kt: fitContentRect` → `FitContentRectTest` 就是这条路的样板。
        // 将来真要引入仪器测试，请连同 compose-ui-test-junit4 依赖一起加回来。

        externalNativeBuild {
            cmake {
                abiFilters += "arm64-v8a"
                arguments += listOf("-DANDROID_STL=c++_static")
            }
        }

        ndk {
            // P1b 仅面向一加15(arm64-v8a)；限单一 ABI 缩短 CI 构建并规避 x86 NDK 差异
            abiFilters += "arm64-v8a"
            // F12：固定 NDK 版本，保证 CI 与本地构建可复现（r30 为 2026 LTS，与 CI 安装版本一致）
            ndkVersion = "30.0.16248370"
        }
    }

    // 只保留中英文资源，剔除 AndroidX 等依赖带入的多语言字符串（约可省几百 KB）。
    // resourceConfigurations 已在 AGP 8.8 起废弃，8.13 中报 deprecation。
    androidResources {
        localeFilters += listOf("zh-rCN", "en")
        // P1+：.tflite 模型不参与 APK 压缩，保证可从 assets 直接 mmap（LiteRT 加载要求）
        noCompress += "tflite"
    }

    // 签名配置分两条路：
    // 1) debug —— 固定绑定入库的 app/debug.keystore（PKCS12）。
    //    动机：以前 CI 从不注入 keystore，AGP 会在每台全新 runner 上自动生成 debug 密钥，
    //    于是两次构建的 debug 包「包名相同、签名不同」⇒ 覆盖安装被系统拒绝
    //    （INSTALL_FAILED_UPDATE_INCOMPATIBLE，一加/ColorOS 提示「证书冲突」）。
    //    仓库 .gitignore 已用 `!debug.keystore` 反忽略该文件，故可入库。
    // 2) release —— 仅在 CI 注入 KEYSTORE_PATH 时创建。缺 Secrets 时 buildTypes 在
    //    配置期暂回退 debug 签名配置（只为不让配置期抛错、连 assembleDebug 一起炸），
    //    但这**不等于**允许这样打 release 包：文件下方 doFirst 闸门（审计02 P0-1）
    //    会在 assembleRelease/bundleRelease 执行期 fail-closed，除非显式传
    //    -PallowDebugSignedRelease=true（本地实验逃生舱，默认关）。
    signingConfigs {
        val bundledDebugKeystore = file("debug.keystore")
        if (bundledDebugKeystore.exists()) {
            maybeCreate("debug").apply {
                storeFile = bundledDebugKeystore
                // Android 官方 debug 密钥约定口令，非机密；入库只为让签名跨构建稳定
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
                // 该密钥库由 openssl 导出为 PKCS12，必须显式声明，
                // 否则默认按 .keystore 后缀当 JKS 解析而报「密钥库格式错误」
                storeType = "PKCS12"
            }
        }

        val keystorePath = System.getenv("KEYSTORE_PATH")
        if (!keystorePath.isNullOrBlank()) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
                // 同上：CI 从 Secrets 解出的是 PKCS12
                storeType = "PKCS12"
            }
        }
    // v0.7.3：供下方 release 签名闸门读取（配置期一次判定）
    releaseSigningPresent = signingConfigs.findByName("release") != null
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            // v0.7.3（安全审计 中-1）：签名仍按旧口径回落 debug 密钥（**不能**在配置期抛 ——
            // release{} 块对所有变体构建都会执行，抛在这里连 assembleDebug 都活不了）；
            // 真正的闸门在文件下方 assembleRelease/bundleRelease 的 **doFirst**（审计02 P0-1）：
            // 真正要打 release 包且没有签名配置时 fail-closed
            // （拒绝静默使用公开在仓库里的 debug 密钥，逃生舱见闸门处注释）。
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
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

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
}

// kotlinOptions 在 KGP 2.2 已废弃，改用 compilerOptions DSL
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.fromTarget(libs.versions.jvmTarget.get()))
    }
}

// v0.7.3（安全审计 中-1）+ 审计02 P0-1 修复：release 打包的签名闸门 —— 没有
// KEYSTORE_PATH 等签名配置时拒绝用公开在仓库里的 debug 密钥打 release
// （同签名 = 任何人可造覆盖安装的恶意更新）。
// 历史教训：v0.7.6 曾把条件写成恒假（与 false 做与运算）并注释「删除逃生舱」，
// 实际效果是把整道闸门关掉、无签名时静默 debug 签名（审计02 P0-1）。现恢复闸门，
// 逃生舱保留为**显式** -PallowDebugSignedRelease=true，默认关；只许本地实验，
// 这样签出的包绝不分发。
// ⚠️ 两轮实证：配置期抛（buildTypes 内）连 assembleDebug 都炸；whenTaskAdded 在
// AGP 注册 assembleRelease 任务本身时就触发（配置期）照样炸 ⇒ 闸门放在 **doFirst**
// （执行期）：只有真正开始打 release 包时才拦，其余构建零影响。
// 读取时机：providers.gradleProperty 在配置期只拿到惰性 Provider、不取值，
// 真正取值（.orNull）在 doFirst 执行期 —— 与闸门同在执行期判定。
val allowDebugSignedRelease = providers.gradleProperty("allowDebugSignedRelease")
tasks.matching { it.name == "assembleRelease" || it.name == "bundleRelease" }.configureEach {
    doFirst {
        val escapeHatch = allowDebugSignedRelease.orNull?.toBoolean() == true
        if (!releaseSigningPresent && !escapeHatch) {
            throw GradleException(
                "release 打包被签名闸门拦截（审计02 P0-1）：未检测到 release 签名配置，" +
                    "拒绝用公开在仓库里的 debug 密钥签 release 包。" +
                    "请配置环境变量 KEYSTORE_PATH（PKCS12 密钥库路径）及 " +
                    "KEYSTORE_PASSWORD / KEY_ALIAS / KEY_PASSWORD 后重试；" +
                    "仅本地实验可显式加 -PallowDebugSignedRelease=true（默认关，" +
                    "这样签出的包绝不分发）。"
            )
        }
        if (!releaseSigningPresent && escapeHatch) {
            logger.warn(
                "⚠️ -PallowDebugSignedRelease=true：本次 release 包将用公开的 debug 密钥签名，" +
                    "仅限本地实验，绝不分发。"
            )
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    // UI 改版：动效（AnimatedContent / AnimatedVisibility / SharedTransitionLayout + spring）
    implementation(libs.compose.animation)

    debugImplementation(libs.compose.ui.tooling)

    // P1+：端侧推理（LiteRT / CompiledModel）。模型文件见 app/src/main/assets/models/
    implementation(libs.litert)

    // T1：EditSnapshot ⇄ JSON（另存预设 / 项目文件 / P3 Rust 契约的共同前提）
    implementation(libs.kotlinx.serialization.json)

    // M0b：纯 Kotlin ARW 预览解析的 JVM 单测
    testImplementation("junit:junit:4.13.2")
    // 批 5：suspend 决策逻辑（TetherProcessor / EditorSessionLifecycle）的 JVM 单测
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}

// 本项目「本地无编译器」⇒ CI 是唯一的编译器，测试失败必须能**从 CI 日志直接读到断言差值**。
// 默认的 Gradle 控制台只打异常类名 + 行号（SHORT 格式），拿不到 `assertArrayEquals` 的
// 「第几个元素、期望多少、实际多少」。2026-09-24 定位 `DetailPass` 的 halo 缺项时，
// 正因为这条看不见差值，只能靠离线逐行复刻去挖 —— 这行配置就是为了不再付那笔账。
tasks.withType<Test>().configureEach {
    testLogging {
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
