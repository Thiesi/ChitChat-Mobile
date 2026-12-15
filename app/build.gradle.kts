plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "io.github.thiesi.chitchat"
    compileSdk = 36

    defaultConfig {
        // Owner-decided public application ID (issue #1, c6726384755); debug adds ".debug". The Kotlin
        // namespace/package stays io.github.thiesi.chitchat.
        applicationId = "de.networkxxiii.chitchat"
        minSdk = 26
        targetSdk = 36
        // versionName 1.0.0 (owner, 2026-11-29). versionCode 4 (2026-12-15) is the internal-testing build with guests, room
        // management, moderation, administration, sharing in and the plain wording; versionCode 3 (the terms slice) stays in
        // internal testing too (owner, 2026-12-09: nothing public until the app is finished), 2 and 1 were earlier builds.
        // A code is never reused. Debug builds say "-dev".
        versionCode = 4
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildTypes {
        debug { applicationIdSuffix = ".debug"; versionNameSuffix = "-dev"; isPseudoLocalesEnabled = true }
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // CI's push check in the shrunk build (#438 a): release plus app/src/r8smoke, signed with the debug key. It exists
        // only with -Pccm.r8Smoke and is never shipped. Release itself doesn't change.
        if (providers.gradleProperty("ccm.r8Smoke").isPresent) create("r8smoke") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    lint {
        warningsAsErrors = true
        // It asks for credentials-play-services-auth below Android 14; passkeys start at 14 here (gradle/libs.versions.toml).
        disable += "CredentialDependency"
    }
}

kotlin { jvmToolchain(17) }

// Live tests are opt-in and never run against private credentials in ordinary CI.
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    if (name != "liveSessionTest") exclude("**/LiveSessionTest.class")
}
tasks.register<org.gradle.api.tasks.testing.Test>("liveSessionTest") {
    group = "verification"
    description = "Explicit live password/session test using ignored .env.integration (never prints credentials)."
    val unitTests = tasks.named<org.gradle.api.tasks.testing.Test>("testDebugUnitTest")
    dependsOn("compileDebugUnitTestKotlin", "processDebugUnitTestJavaRes")
    testClassesDirs = unitTests.get().testClassesDirs
    classpath = unitTests.get().classpath
    include("**/LiveSessionTest.class")
    systemProperty("chitchat.liveConfig", rootProject.file(".env.integration").absolutePath)
    outputs.upToDateWhen { false }
    outputs.cacheIf { false }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.androidx.exifinterface)
    implementation(libs.compose.material3)
    implementation(libs.compose.tooling.preview)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.process)
    implementation(libs.navigation.compose)
    implementation(libs.datastore.preferences)
    implementation(libs.okhttp)
    implementation(libs.okhttp.sse)
    implementation(libs.serialization.json)
    implementation(libs.unifiedpush.connector)
    implementation(libs.unifiedpush.embedded.fcm)
    implementation(libs.installreferrer)
    implementation(libs.tink)
    implementation(libs.zxing.core)
    implementation(libs.androidx.credentials) {
        // Only its classes for apps that store passkeys use this, and it would bring AppCompat and fragments along.
        exclude(group = "androidx.biometric")
    }
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.okhttp.tls)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test)
    androidTestImplementation(libs.compose.ui.test.accessibility)
    androidTestImplementation(libs.androidx.test.ext)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(libs.okhttp.tls)
    debugImplementation(libs.compose.tooling)
    debugImplementation(libs.compose.ui.test.manifest)
}

// Every artifact the release app ships must be covered by the in-app open-source licences list, one by
// one or by a group rule. Transitive dependencies are where this drifts; the build job runs this check.
val checkLicenceCoverage by tasks.registering {
    group = "verification"
    description = "Fails when a release runtime artifact isn't covered by assets/licenses/oss_licenses.json."
    val list = layout.projectDirectory.file("src/main/assets/licenses/oss_licenses.json")
    inputs.file(list)
    notCompatibleWithConfigurationCache("Resolves releaseRuntimeClasspath when run.")
    doLast {
        @Suppress("UNCHECKED_CAST")
        val entries = groovy.json.JsonSlurper().parse(list.asFile) as List<Map<String, Any?>>
        val rules = entries.flatMap { (it["covers"] as List<*>).map { rule -> rule.toString() } }
            .map { rule -> Regex(rule.split('*').joinToString(".*") { Regex.escape(it) }) }
        val shipped = configurations.getByName("releaseRuntimeClasspath").incoming.resolutionResult.allComponents
            .mapNotNull { it.id as? org.gradle.api.artifacts.component.ModuleComponentIdentifier }
            .map { "${it.group}:${it.module}" }.toSortedSet()
        val missing = shipped.filter { id -> rules.none { it.matches(id) } }
        if (missing.isNotEmpty()) throw GradleException(
            "Not in the open-source licences list (src/main/assets/licenses/oss_licenses.json):\n" + missing.joinToString("\n"))
        logger.lifecycle("Licence coverage: ${shipped.size} release artifacts covered.")
    }
}
