import com.android.build.api.variant.HostTestBuilder
import java.util.zip.ZipFile
import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.protobuf)
  // Writes the dependencies and their licenses to res/raw/aboutlibraries.json, for Settings.
  alias(libs.plugins.aboutlibraries)
}

// The commit a build is made from: the one CI builds, else the checkout's, else "dev".
val commit =
  providers.environmentVariable("GITHUB_SHA").orNull?.take(7)
    ?: runCatching {
        providers.exec {
            commandLine("git", "rev-parse", "--short=7", "HEAD")
            isIgnoreExitValue = true
          }
          .standardOutput.asText.get().trim()
      }
      .getOrNull()
      ?.ifEmpty { null }
    ?: "dev"

// Which app a release build is: `-Plookout.channel=` release (the default: casa.nerds.lookout,
// "Lookout"), edge (casa.nerds.lookout.edge, "Lookout Edge", the edge releases) or dev
// (casa.nerds.lookout.dev, "Lookout Dev", pull request builds). A debug build is always dev. Each
// installs next to the others; edge and dev take their name and launcher tile color from
// src/<channel>/res, and only release and edge update themselves (update/UpdateSettings.kt).
val releaseChannel = providers.gradleProperty("lookout.channel").getOrElse("release")
require(releaseChannel in listOf("release", "edge", "dev")) { "lookout.channel is release, edge or dev, not $releaseChannel" }

fun com.android.build.api.dsl.ApplicationBuildType.channel(name: String) {
  if (name != "release") applicationIdSuffix = ".$name"
  buildConfigField("String", "CHANNEL", "\"$name\"")
}

/** The NDK that strips the native libraries, when the machine names one. */
val ndkHome: String? = providers.environmentVariable("ANDROID_NDK_HOME").orNull

android {
  ndkHome?.let { home ->
    ndkPath = home
    // Another version than the one the plugin expects is refused unless it is named.
    ndkVersion = file("$home/source.properties").readLines().first { it.startsWith("Pkg.Revision") }.substringAfter('=').trim()
  }
  namespace = "casa.nerds.lookout"
  compileSdk {
    version = release(37) { minorApiLevel = 2 }
  }
  defaultConfig {
    applicationId = "casa.nerds.lookout"
    // An unlock by a strong biometric or the screen lock, which every change asks, starts with Android 11.
    minSdk = 30
    targetSdk = 37
    // CI sets these for each build; local builds stay at 1 / "dev".
    versionCode = providers.environmentVariable("LOOKOUT_VERSION_CODE").orNull?.toInt() ?: 1
    versionName = providers.environmentVariable("LOOKOUT_VERSION_NAME").orNull ?: "dev"
    buildConfigField("String", "COMMIT", "\"$commit\"")
  }

  // Release signing comes from the environment (CI secrets); without it the release APK is unsigned.
  val keystore = providers.environmentVariable("LOOKOUT_KEYSTORE").orNull
  signingConfigs {
    // A debug key kept in the repo (its password is the public "android"), so local and CI builds
    // share one signature.
    getByName("debug") {
      storeFile = rootProject.file("dev/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
    if (keystore != null) {
      create("release") {
        storeFile = file(keystore)
        storePassword = providers.environmentVariable("LOOKOUT_KEYSTORE_PASSWORD").get()
        keyAlias = providers.environmentVariable("LOOKOUT_KEY_ALIAS").get()
        keyPassword = providers.environmentVariable("LOOKOUT_KEY_PASSWORD").get()
      }
    }
  }

  buildTypes {
    debug { channel("dev") }
    release {
      // Without a release key the repo's debug key signs it.
      signingConfig = signingConfigs.getByName(if (keystore != null) "release" else "debug")
      // R8 and the baseline profiles are what make Compose smooth; debug builds stutter.
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      channel(releaseChannel)
    }
    // The release build with readable names, open to simpleperf and Perfetto from adb: it shows
    // where the release build spends its time. Never shipped.
    create("profile") {
      initWith(getByName("release"))
      matchingFallbacks += "release"
      proguardFiles("proguard-profile.pro")
    }
  }
  sourceSets {
    getByName("debug").res.directories.add("src/dev/res")
    if (releaseChannel != "release") listOf("release", "profile").forEach { getByName(it).res.directories.add("src/$releaseChannel/res") }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  // Lookout is in English only; this keeps a library's translated labels from mixing other languages in.
  androidResources { localeFilters += "en" }
  buildFeatures {
    compose = true
    aidl = false
    buildConfig = true
    shaders = false
  }

  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
      // Bouncy Castle jars each ship the same license and version files.
      excludes += "/META-INF/{LICENSE.md,NOTICE.md,versions/9/OSGI-INF/MANIFEST.MF}"
    }
    // These libraries come stripped from their AARs. The terminal's does not: 10 of its 12 MB are debug symbols, which
    // the NDK named by ANDROID_NDK_HOME takes out, as on the runners of CI. Without one it is packaged as it comes.
    jniLibs {
      keepDebugSymbols +=
        (listOf("libandroidx.graphics.path.so", "libimage_processing_util_jni.so", "libsurface_util_jni.so") + listOfNotNull("libjni_cb_term.so".takeIf { ndkHome == null })).map { "**/$it" }
    }
  }
}

/**
 * Puts the profile of the app ([compiled], what the build made of src/main/baselineProfiles and of
 * the libraries' own) in its [assets], where Android 15 and later reads it at the install and
 * compiles the app by it, before its first start. The Android plugin packages the profile of
 * Android 9 to 11 alone, for the profileinstaller library, which leaves the compiling to a night;
 * the one of Android 12 and later is in a .dm file beside the APK, which only a store sends.
 */
@CacheableTask
abstract class PackageInstallProfile : DefaultTask() {
  @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val compiled: ConfigurableFileCollection
  @get:OutputDirectory abstract val assets: DirectoryProperty

  @TaskAction
  fun write() {
    val profiles =
      compiled.asFileTree.files.filter { it.name.endsWith(".dm") }.map { dm -> ZipFile(dm).use { zip -> zip.getInputStream(zip.getEntry("primary.prof")).readBytes() } }
    // A profile starts with "pro", a zero byte and its version: 015 since Android 12.
    val profile = profiles.singleOrNull { it.decodeToString(4, 7) == "015" } ?: error("no single profile of Android 12 among the ${profiles.size} built")
    assets.file("art-profile/baseline.prof").get().asFile.apply { parentFile.mkdirs() }.writeBytes(profile)
  }
}

androidComponents {
  // CI tests the build it packages, so it compiles the sources once: testReleaseUnitTest next to testDebugUnitTest.
  beforeVariants(selector().withBuildType("release")) { it.hostTests[HostTestBuilder.UNIT_TEST_TYPE]?.enable = true }
  onVariants { variant ->
    if (variant.buildType == "debug") return@onVariants
    val name = variant.name.replaceFirstChar(Char::uppercase)
    val profile = tasks.register<PackageInstallProfile>("package${name}InstallProfile") { compiled.from(tasks.named("compile${name}ArtProfile")) }
    variant.sources.assets?.addGeneratedSourceDirectory(profile, PackageInstallProfile::assets)
  }
}

kotlin {
  jvmToolchain(17)
}

// A warning stops the build, so none is left to hide the next one. The instrumented tests keep theirs for now.
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
  if ("AndroidTest" !in name) compilerOptions.allWarningsAsErrors = true
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  // Hands Android the baseline profiles before Android 15, which reads them in the APK (PackageInstallProfile).
  implementation(libs.androidx.profileinstaller)
  implementation(libs.androidx.activity.compose)

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material3.adaptive.navigation.suite)
  implementation(libs.androidx.compose.material3.adaptive)
  implementation(libs.androidx.window)
  // Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  // Instrumented tests
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Local tests: jUnit, coroutines, Android runner
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)

  // Instrumented tests: jUnit rules and runners
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)

  // Writes ask for the screen lock or a fingerprint first
  implementation(libs.androidx.biometric)

  // Expressions typed by a person or held by the cluster
  implementation(libs.re2j)

  // Cluster access
  implementation(libs.okhttp)
  implementation(libs.snakeyaml.engine)
  implementation(libs.bouncycastle.pkix)
  implementation(libs.kotlinx.serialization.json)
  testImplementation(libs.okhttp.mockwebserver)
  testImplementation(libs.okhttp.tls)

  // Talos API: gRPC over OkHttp HTTP/2, TLS from Bouncy Castle for Ed25519 and EC client keys
  implementation(libs.bouncycastle.tls)
  implementation(libs.protobuf.javalite)

  // The terminal of the shell: a Compose view over libvterm. Left out of what it asks for: the
  // view libraries, which it never calls.
  implementation(libs.termlib) {
    exclude(group = "androidx.appcompat")
    exclude(group = "com.google.android.material")
  }

  // QR import: the camera through CameraX and the decoding by ZXing, neither needs Google Play services.
  implementation(libs.androidx.camera.camera2)
  implementation(libs.androidx.camera.lifecycle)
  implementation(libs.androidx.camera.view)
  implementation(libs.zxing.core)

  // Navigation
  implementation(libs.androidx.navigation3.ui)
  implementation(libs.androidx.navigation3.runtime)
  implementation(libs.androidx.lifecycle.viewmodel.navigation3)
}

protobuf {
  protoc { artifact = "com.google.protobuf:protoc:${libs.versions.protobuf.get()}" }
  generateProtoTasks {
    all().forEach { task ->
      task.builtins { create("java") { option("lite") } }
    }
  }
}

// `-Pscale` turns on the benchmarks (ScaleBenchmark, LogParseBenchmark), which the normal test run skips.
val scale = providers.gradleProperty("scale").isPresent

tasks.withType<Test>().configureEach {
  environment("LD_PRELOAD", "/usr/lib/x86_64-linux-gnu/faketime/libfaketime.so.1")
  environment("FAKETIME", "+${System.getenv("LOOKOUT_DAYS")}d")
  environment("FAKETIME_DONT_FAKE_MONOTONIC", "1")
  systemProperty("lookout.scale", scale)
  systemProperty("lookout.scale.out", layout.buildDirectory.file("reports/scale-benchmark.md").get().asFile.path)
  // A benchmark is asked for its numbers of now, never for a cached result.
  if (scale) outputs.upToDateWhen { false }
  // The log of a run is where a failure in CI is read: it says what was expected.
  testLogging { exceptionFormat = TestExceptionFormat.FULL }
}
