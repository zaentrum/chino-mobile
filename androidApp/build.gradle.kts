import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

// --- CI build inputs (all optional; defaults preserve local/dev behaviour) ---
// versionCode: VERSION_CODE, which a release build must be given - the one
// Play takes next, above the last it has (the CI release job asks for it);
// debug builds default to 1.
val ciVersionCode = System.getenv("VERSION_CODE")?.toIntOrNull()
// Release signing: CI decodes a base64 upload keystore to SIGNING_KEYSTORE_FILE.
val releaseKeystore = System.getenv("SIGNING_KEYSTORE_FILE")?.takeIf { it.isNotBlank() && file(it).exists() }
// OAuth redirect scheme. The app signs in with ONE redirect URI on every build
// type, debug included: cloud.nalet.chino:/oauth/callback — exactly what the
// operator's OIDC client registers (README, "Sign-in"). A SEPARATE identifier
// from the published app id: it stays cloud.nalet.chino although the app id
// is io.github.zaentrum.chino. Must equal shared's OAuthRedirect.SCHEME; the
// appAuthRedirectScheme placeholder below routes the callback to AppAuth.
val oauthRedirectScheme = "cloud.nalet.chino"

// Neutral self-host server defaults. The client resolves its live server (API
// base + OIDC issuer/client) from the persisted ServerConfig set via the in-app
// Add-Server flow, so these are only non-UI fallbacks before a server is
// connected. The committed default is EMPTY — an operator building their own
// distribution can inject real values without code changes via gradle project
// properties (-PapiBaseUrl=..., -PoidcIssuer=..., or gradle.properties /
// ~/.gradle/gradle.properties / ORG_GRADLE_PROJECT_* env vars).
fun prop(name: String): String = (project.findProperty(name) as? String) ?: ""
val apiBaseUrl = prop("apiBaseUrl")
val oidcIssuer = prop("oidcIssuer")
// The product's Cast application, as registered in Google's Cast developer
// console (-PcastApplicationId=...): the phone then asks the TV for it, and
// loads each title with the request of the casting chapter (section 14.6.1).
// EMPTY by default - none is registered - and the phone casts to Google's
// default receiver as before.
val castApplicationId = prop("castApplicationId")

kotlin {
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    sourceSets {
        androidMain.dependencies {
            implementation(projects.shared)
            implementation(libs.androidx.core.ktx)
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.lifecycle.runtime.ktx)
            implementation(libs.androidx.browser)
            // MainActivity is a FragmentActivity on an AppCompat theme: the
            // Cast button's device chooser and the mini controller are
            // fragments, and Google's Cast widgets are AppCompat widgets.
            implementation(libs.androidx.appcompat)
            implementation(libs.appauth)
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
        }
        // Compose UI Test stack — instrumented (runs on the device under
        // `am instrument`). androidInstrumentedTest is the Kotlin-MPP name
        // for what the standalone AGP plugin calls `androidTest`.
        getByName("androidInstrumentedTest").dependencies {
            implementation(projects.shared)
            implementation(libs.junit)
            implementation(libs.androidx.test.runner)
            implementation(libs.androidx.test.rules)
            implementation(libs.androidx.test.ext.junit)
            implementation(libs.compose.ui.test.junit4)
            implementation(compose.ui)
            implementation(compose.material3)
            // Needed at runtime so the test APK can launch composables in
            // an empty ComponentActivity host.
            implementation(libs.compose.ui.test.manifest)
            // Google's Cast widgets, driven on the device (CastWidgetsInstrumentedTest).
            implementation(libs.play.services.cast.framework)
            implementation(libs.androidx.mediarouter)
        }
    }
}

// Published applicationId base. Forks override with -PchinoAppId=... (or in
// gradle.properties); defaults to the project's OSS reverse-DNS id from its
// GitHub org Pages (io.github.zaentrum ← zaentrum.github.io) — portable on
// hand-off, not tied to any operator's domain. The Kotlin `namespace` below is
// the internal code namespace and is intentionally separate (still
// cloud.nalet.chino.*); the OAuth redirect scheme is separate too.
val chinoAppId = (project.findProperty("chinoAppId") as? String) ?: "io.github.zaentrum.chino"

android {
    namespace = "cloud.nalet.chino.mobile.android"
    compileSdk = 36

    defaultConfig {
        // Single unified app id — no product flavors. Forks override via
        // -PchinoAppId; debug builds append ".debug" (see buildTypes below).
        applicationId = chinoAppId
        minSdk = 24
        targetSdk = 36
        versionCode = ciVersionCode ?: 1
        versionName = "0.2.6"
        // AndroidJUnitRunner — invoked by `am instrument` to enumerate +
        // execute @Test methods inside the androidInstrumentedTest APK.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        resValue("string", "app_name", "Chino")

        // Neutral bring-your-own-server client: everything below is an internal,
        // non-UI fallback only (empty by default). The connected server's
        // /api/config + OIDC discovery supplies the real values at runtime.
        buildConfigField("String", "API_BASE_URL", "\"$apiBaseUrl\"")
        // Add-Server prefill: blank (neutral) — empty field, generic placeholder,
        // no baked operator URL.
        buildConfigField("String", "SERVER_PRESET", "\"\"")
        buildConfigField("String", "OIDC_ISSUER", "\"$oidcIssuer\"")
        buildConfigField("String", "OIDC_CLIENT_ID", "\"chino\"")
        buildConfigField("String", "DISPLAY_NAME", "\"Chino\"")
        // No flavors anymore; kept as a stable tag for telemetry / bug reports.
        buildConfigField("String", "FLAVOR_NAME", "\"prod\"")
        // The receiver the phone asks for (shared cast/ChinoCastOptionsProvider).
        resValue("string", "chino_cast_application_id", castApplicationId)
        // The same redirect scheme for every variant (see oauthRedirectScheme).
        // A debug and a release build installed side by side therefore both
        // answer it, and Android asks which app finishes the sign-in.
        manifestPlaceholders["appAuthRedirectScheme"] = oauthRedirectScheme
    }

    signingConfigs {
        // Optional STABLE debug keystore. When a `debug.keystore` is present in
        // this module, every build (local + CI) shares ONE debug signature, so
        // `adb install -r` updates the app in place without wiping app data and
        // devices keep their login across sideloaded updates. Debug keys are
        // public by design (the standard password is "android"), so no real
        // keystore is committed — drop your own `debug.keystore` here (or let
        // AGP auto-generate the default `~/.android/debug.keystore`). The
        // release/upload key still comes from CI env vars below.
        val debugKeystore = file("debug.keystore")
        if (debugKeystore.exists()) {
            getByName("debug") {
                storeFile = debugKeystore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
        // Supplied by CI via env (base64 upload keystore -> SIGNING_KEYSTORE_FILE).
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("SIGNING_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (releaseKeystore != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    // English only: the app's own words are English, and the libraries'
    // translations would put Google's Cast screens in the phone's language
    // beside ours ("playing on", "stop casting"). Dates and numbers still
    // follow the phone's locale - they are formatted from it, not read from
    // resources. This goes when the app gets translations of its own.
    androidResources {
        localeFilters += "en"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // `kotlinOptions { jvmTarget = ... }` is only valid with the kotlin-android
    // plugin; we set jvmTarget on androidTarget above instead.
    buildFeatures {
        buildConfig = true
    }
    packaging {
        resources.excludes += setOf(
            "/META-INF/{AL2.0,LGPL2.1}",
            "/META-INF/INDEX.LIST",
        )
    }
}

// A release build takes its versionCode from VERSION_CODE, never the debug
// default: Play refuses a code at or below the last one it has, and an
// upload built without it would carry 1. Checked once the task graph is
// known, and only where it packages a release - an APK or a bundle
// (assembleRelease, bundleRelease, installRelease, and `build`, which
// assembles one): a debug build, the tests (testReleaseUnitTest too), lint
// (lintRelease too) and `check` need none.
val releaseOutputs = setOf("packageRelease", "packageReleaseBundle", "packageReleaseUniversalApk", "signReleaseBundle")
gradle.taskGraph.whenReady {
    val packagesRelease = allTasks.any { it.project == project && it.name in releaseOutputs }
    if (packagesRelease && ciVersionCode == null) {
        throw GradleException("A release build needs VERSION_CODE: the versionCode Play takes next, above the last one it has.")
    }
}
