import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import org.gradle.api.file.Directory
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Sync
import org.gradle.api.tasks.testing.Test
import org.gradle.process.CommandLineArgumentProvider

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.roborazzi)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

android {
  namespace = "com.example"
  compileSdk = 36

  defaultConfig {
    applicationId = "com.aistudio.salarycompanion.arifi"
    minSdk = 24
    targetSdk = 35
    versionCode = 133
    versionName = "1.3.3"
    val envPublishableKey = rootProject.file(".env").takeIf { it.exists() }?.readLines()
      ?.firstOrNull { it.trim().startsWith("SUPABASE_PUBLISHABLE_KEY=") }
      ?.substringAfter("=")?.trim()?.removeSurrounding("\"")
    val supabasePublishableKey = (System.getenv("SUPABASE_PUBLISHABLE_KEY") ?: envPublishableKey)
      ?.takeIf { it.isNotBlank() && !it.contains("YOUR_SUPABASE") }
      ?: "sb_publishable_K0hD3zHsZ44F0rbhBAksug__dUtXPCi"
    val envGoogleWebClientId = rootProject.file(".env").takeIf { it.exists() }?.readLines()
      ?.firstOrNull { it.trim().startsWith("GOOGLE_WEB_CLIENT_ID=") }
      ?.substringAfter("=")?.trim()?.removeSurrounding("\"")?.removeSurrounding("'")
    val sysGoogleWebClientId = System.getenv("GOOGLE_WEB_CLIENT_ID")
      ?.trim()?.removeSurrounding("\"")?.removeSurrounding("'")
    val googleWebClientId = (sysGoogleWebClientId?.takeIf { it.isNotBlank() } ?: envGoogleWebClientId)
      ?.takeIf { it.isNotBlank() && !it.contains("YOUR_GOOGLE", ignoreCase = true) }
      ?.replace("\\", "\\\\")
      ?.replace("\"", "\\\"")
      ?: ""
    buildConfigField("String", "SUPABASE_URL", "\"https://uhltmyilhsjusssvughr.supabase.co\"")
    buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", "\"$supabasePublishableKey\"")
    buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"$googleWebClientId\"")

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.getByName("release")
    }
    debug { signingConfig = signingConfigs.getByName("debugConfig") }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all {
        it.maxHeapSize = "2048m"
      }
    }
  }
}

ksp {
  arg("room.schemaLocation", "$projectDir/schemas")
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("SUPABASE_PUBLISHABLE_KEY")
  ignoreList.add("GOOGLE_WEB_CLIENT_ID")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

class RobolectricOfflineArgsProvider(
  @get:Internal
  val dependencyDir: Provider<Directory>,
  @get:Input
  val artifactCoordinates: List<String>,
) : CommandLineArgumentProvider {
  override fun asArguments(): Iterable<String> = listOf(
    "-Drobolectric.offline=true",
    "-Drobolectric.dependency.dir=${dependencyDir.get().asFile.absolutePath}",
  )
}

// One non-transitive configuration per SDK version prevents Gradle conflict resolution
// from keeping only the highest version of org.robolectric:android-all-instrumented.
val robolectricArtifactProviders = listOf(
  33 to libs.robolectric.android.all.api33,
  34 to libs.robolectric.android.all.api34,
  35 to libs.robolectric.android.all.api35,
  36 to libs.robolectric.android.all.api36,
)

val robolectricOfflineConfigurations = robolectricArtifactProviders.map { (apiLevel, artifact) ->
  configurations.create("robolectricAndroidAllApi$apiLevel") {
    description = "Pre-staged Robolectric android-all-instrumented JAR for API $apiLevel."
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
  }.also { cfg ->
    dependencies.add(cfg.name, artifact)
  }
}

val robolectricOfflineDir = layout.buildDirectory.dir("robolectric-offline")
val prepareRobolectricOfflineDeps by tasks.registering(Sync::class) {
  description = "Copies all Gradle-resolved Robolectric android-all-instrumented JARs for offline unit tests."
  from(robolectricOfflineConfigurations)
  into(robolectricOfflineDir)
}

val robolectricOfflineArtifacts = robolectricArtifactProviders.map { (_, provider) ->
  provider.get().let { "${it.group}:${it.name}:${it.version}" }
}

tasks.withType<Test>().configureEach {
  dependsOn(prepareRobolectricOfflineDeps)
  jvmArgumentProviders.add(
    RobolectricOfflineArgsProvider(
      dependencyDir = robolectricOfflineDir,
      artifactCoordinates = robolectricOfflineArtifacts,
    )
  )
}

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.biometric)
  // implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  // implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  // implementation(libs.coil.compose)
  implementation(libs.converter.moshi)
  implementation(libs.firebase.ai)
  // Uncomment to use Firestore:
  // implementation(libs.firebase.firestore)

  // Firebase Auth with Google Sign-In requires all of the following to be uncommented together.
  // If you are using Firebase Auth with other providers (e.g. Email/Password), you may only need
  // firebase-auth.
  // implementation(libs.firebase.auth)
  implementation(libs.androidx.credentials)
  implementation(libs.androidx.credentials.play.services)
  implementation(libs.googleid)
  implementation(libs.firebase.appcheck.recaptcha)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.logging.interceptor)
  implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  // implementation(libs.play.services.location)
  implementation(libs.play.services.ads)
  implementation(libs.retrofit)
  implementation(libs.androidx.work.runtime.ktx)
  testImplementation(libs.androidx.work.testing)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.compose)
  testImplementation(libs.roborazzi.junit.rule)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  "ksp"(libs.moshi.kotlin.codegen)
}
