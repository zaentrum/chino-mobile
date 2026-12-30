import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.time.Duration

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

kotlin {
    // App-wide experimental opt-ins. Top-level compilerOptions propagates to
    // ALL targets; the Native/iOS compile is stricter than Android's (FlowRow /
    // FlowColumn layout + foundation APIs used across the shared Compose UI).
    compilerOptions {
        optIn.add("androidx.compose.foundation.ExperimentalFoundationApi")
        optIn.add("androidx.compose.foundation.layout.ExperimentalLayoutApi")
    }

    // jvmTarget lives on each JVM-flavoured target — multiplatform's top-level
    // compilerOptions doesn't expose it, so we set it on androidTarget only.
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    listOf(iosX64(), iosArm64(), iosSimulatorArm64()).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "shared"
            isStatic = true
            // Surface MainViewController() to Swift so iosApp/ContentView.swift can host it.
            export(libs.voyager.navigator)
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            // Extended Material icon set — gives us lucide-like glyphs
            // (Movie/Film, Tv, NotificationsActive, etc.) that the core
            // material icon set doesn't ship.
            implementation(compose.materialIconsExtended)
            implementation(compose.components.resources)
            implementation(compose.components.uiToolingPreview)
            implementation(compose.ui)

            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            // The app's lifecycle in common code — whether it is in the
            // foreground, for the notices poll. compose.ui brings the same
            // version already; declared because commonMain uses it.
            implementation(libs.lifecycle.runtime.compose)

            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.client.logging)
            implementation(libs.ktor.serialization.kotlinx.json)

            api(libs.voyager.navigator)
            implementation(libs.voyager.screenmodel)
            implementation(libs.voyager.transitions)

            implementation(libs.coil.compose)
            implementation(libs.coil.network.ktor)

            // Lucide icons — vendored as ImageVectors in
            // commonMain/com/composables/icons/lucide/Lucide.kt (same package +
            // accessor API). The external icons-lucide-cmp artifact only ships a
            // Kotlin 2.2.x iOS klib (ABI 2.2.0), unreadable by this project's
            // Kotlin 2.1.0 Native compiler; vendoring keeps iOS buildable
            // without a toolchain bump. Re-generate via tools/gen_lucide.py.
        }

        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
            implementation(libs.androidx.datastore.preferences)
            // androidx.activity.compose.BackHandler — the player owns the
            // system-back press explicitly (bug #151: implicit Voyager
            // beta03 back-redispatch looped Detail<->Player).
            implementation(libs.androidx.activity.compose)
            // androidx.core.view.WindowInsetsControllerCompat is used in
            // the PlayerScreen's fullscreen toggle to hide/show system
            // bars — it ships in androidx.core-ktx.
            implementation(libs.androidx.core.ktx)
            // Media3 lives here (not in androidApp) because the
            // `expect class PlayerScreen` actual is defined in
            // shared/src/androidMain. iOS will get its own actual using
            // AVPlayer; no shared media deps for now.
            implementation(libs.media3.exoplayer)
            implementation(libs.media3.exoplayer.hls)
            implementation(libs.media3.ui)
            implementation(libs.media3.datasource.okhttp)
            // On-disk media cache (SimpleCache/CacheDataSource/CacheWriter) for
            // the Zap client-side prefetch + StandaloneDatabaseProvider backing
            // it. Transitively present via exoplayer; declared explicitly.
            implementation(libs.media3.datasource)
            implementation(libs.media3.database)
            // media3-extractor exposes DefaultSubtitleParserFactory which
            // PlayerScreen passes to SingleSampleMediaSource.Factory so
            // VTT side-cars get parsed during extraction (Media3 1.5+
            // requirement; without it the player crashes mid-prepare
            // with "Legacy decoding is disabled" for text/vtt samples).
            implementation(libs.media3.extractor)
            // Google Cast sender (cast/): the framework, its device
            // discovery, the AppCompat its widgets are themed with, and the
            // mini controller fragment hosted in Compose.
            implementation(libs.play.services.cast.framework)
            implementation(libs.androidx.mediarouter)
            implementation(libs.androidx.appcompat)
            implementation(libs.androidx.fragment.compose)
            implementation(libs.androidx.lifecycle.process)
        }

        // androidUnitTest builds the Cast SDK's MediaInfo, whose custom data
        // is an org.json object - only stubbed in the unit tests' android.jar.
        getByName("androidUnitTest").dependencies {
            implementation(libs.org.json)
        }

        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }

        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }

        // Downloads (androidMain downloads/): Media3's DownloadService,
        // restarted by WorkManager below Android 12, and the WorkManager job
        // that sends the positions played without a connection.
        androidMain.dependencies {
            implementation(libs.media3.exoplayer.workmanager)
            implementation(libs.androidx.work.runtime)
        }
        // The downloads' Android layer, tested on the JVM: Media3 fetching
        // from a server stood up in the test into its cache, and playing it
        // back without one (androidUnitTest downloads/).
        getByName("androidUnitTest").dependencies {
            implementation(libs.robolectric)
            implementation(libs.okhttp.mockwebserver)
            // The player's menus and the title actions, laid out on the JVM
            // (Robolectric): what TalkBack is told, the sizes of what is pressed.
            implementation(libs.compose.ui.test.junit4)
            implementation(libs.compose.ui.test.manifest)
            implementation(libs.espresso.idling.resource)
            // The limit of each single test (TestLimit): a listener of the
            // JUnit Platform, which runs the JUnit 4 tests through its
            // vintage engine. kotlin.test stays on JUnit 4.
            implementation(libs.kotlin.test.junit)
            implementation(libs.junit.vintage.engine)
            implementation(libs.junit.platform.launcher)
        }
    }
}

// The simulator the iOS tests run on: `-PiosSimulatorDevice=<name or UDID>`
// (the workflow passes the UDID of one it creates for the run). Without it the
// Kotlin plugin's default device is used.
providers.gradleProperty("iosSimulatorDevice").orNull?.let { simulator ->
    tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest>().configureEach {
        device.set(simulator)
    }
}

android {
    namespace = "cloud.nalet.chino.mobile.shared"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // androidUnitTest runs Media3's plain classes (Format, TrackGroup, the
    // track selections) on the JVM. They call android.text.TextUtils and
    // android.util.Log, which the unit-test android.jar only stubs: let the
    // stubs answer defaults instead of throwing. (commonTest calls none.)
    testOptions {
        unitTests.isReturnDefaultValues = true
        // The test manifest's activity for the Compose tests (ui-test-manifest).
        unitTests.isIncludeAndroidResources = true
    }
}

// A test that fails shows its whole stack in the build's log (issue 32): the
// workflow keeps the log, and the first line alone doesn't say which step threw.
// Each single test has a limit of its own (TestLimit, on the JUnit Platform):
// one that hangs fails by itself, named, its threads' stacks in the log. The
// task's limit below the CI job's stays for what hangs outside every test.
tasks.withType<Test>().configureEach {
    timeout.set(Duration.ofMinutes(12))
    useJUnitPlatform()
    // Seconds a single test may take; -PtestLimit=<seconds> for another.
    systemProperty("chino.test.limit", providers.gradleProperty("testLimit").getOrElse("90"))
    addTestOutputListener(TestOutputListener { _, event ->
        if (event.message.startsWith("TEST LIMIT:")) logger.lifecycle(event.message.trimEnd())
    })
    testLogging {
        events(
            org.gradle.api.tasks.testing.logging.TestLogEvent.STARTED,
            org.gradle.api.tasks.testing.logging.TestLogEvent.FAILED,
        )
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
