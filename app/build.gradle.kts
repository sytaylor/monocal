import com.android.build.api.artifact.SingleArtifact
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.w3c.dom.Element
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// First-run values that are personal to whoever builds the app: which accounts to show, and which
// words mark a background block. They live in personal.properties, outside version control, so
// nothing about the builder is ever published with the source. No file means a generic build.
// -Pgeneric ignores the file, for a build that is going to be handed to other people.
val personal = Properties().apply {
    if (!providers.gradleProperty("generic").isPresent) rootProject.file("personal.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}
fun personalList(key: String): List<String> = personal.getProperty(key, "").split(',').map { it.trim() }.filter { it.isNotEmpty() }
val seedAccounts = personalList("seedAccounts")
require(seedAccounts.all { Regex("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+").matches(it) }) {
    "personal.properties: seedAccounts must be a comma-separated list of email addresses"
}
// The id Android knows the installed app by. An app can only be updated by a build with the same id
// (and the same signing key), so someone who installed under another id can keep it here.
val appId = personal.getProperty("applicationId", "io.github.sytaylor.monocal").trim()
require(Regex("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+").matches(appId)) { "personal.properties: applicationId must look like com.example.app" }
val seedStripWords = personalList("stripWords")
require(seedStripWords.all { Regex("[\\p{L}\\p{N} '\\-]{1,40}").matches(it) }) {
    "personal.properties: stripWords must be a comma-separated list of plain words or short phrases"
}

android {
    namespace = "io.github.sytaylor.monocal"
    compileSdk = 35

    defaultConfig {
        applicationId = appId
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0"
        buildConfigField("String", "SEED_ACCOUNTS", "\"${seedAccounts.joinToString(",")}\"")
        buildConfigField("String", "SEED_STRIP_WORDS", "\"${seedStripWords.joinToString(",")}\"")
    }
    buildFeatures {
        buildConfig = true
    }
    buildTypes {
        release {
            // Shrinks the app to the code it uses. The release APK leaves Gradle unsigned on purpose:
            // install.sh signs it afterwards, so no build plugin is ever handed the signing key.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    dependenciesInfo {
        // Leave out the encrypted list of dependencies that only Google Play can read.
        includeInApk = false
        includeInBundle = false
    }
    lint {
        abortOnError = true
        warningsAsErrors = true
        checkReleaseBuilds = true
        // Version nags, not defects. Versions here are pinned on purpose and moved deliberately.
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion", "OldTargetApi")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
    }
}

// No runtime dependencies. The app uses the Android framework and the Kotlin standard library, nothing else.
dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation(kotlin("test"))
}

/**
 * The promises Monocal makes are few enough to check on every build, against the manifest
 * that actually ships (after every library and plugin has had its say):
 *
 *  - it asks for READ_CALENDAR and nothing else, so it cannot reach the network or write a calendar
 *  - only the launcher activity and the widget receiver can be started by other apps
 *  - settings are not copied to cloud backup
 *  - a release build cannot be attached to with a debugger
 *
 * If a future change or dependency breaks one of these, the build fails here.
 */
abstract class CheckManifest : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val manifest: RegularFileProperty
    @get:Input abstract val release: Property<Boolean>
    @get:OutputFile abstract val report: RegularFileProperty

    @TaskAction
    fun check() {
        val ns = "http://schemas.android.com/apk/res/android"
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(manifest.get().asFile)
        fun all(tag: String): List<Element> = doc.getElementsByTagName(tag).let { l -> (0 until l.length).map { l.item(it) as Element } }
        val problems = ArrayList<String>()

        val wanted = setOf("android.permission.READ_CALENDAR")
        val asked = (all("uses-permission") + all("uses-permission-sdk-23")).map { it.getAttributeNS(ns, "name") }.toSet()
        if (asked != wanted) problems += "permissions are $asked, must be exactly $wanted"

        val open = setOf("io.github.sytaylor.monocal.ui.MainActivity", "io.github.sytaylor.monocal.widget.AgendaWidget")
        val exported = listOf("activity", "activity-alias", "service", "receiver", "provider").flatMap(::all)
            .filter { it.getAttributeNS(ns, "exported") == "true" }.map { it.getAttributeNS(ns, "name") }.toSet()
        if (exported != open) problems += "exported components are $exported, must be exactly $open"

        val app = all("application").single()
        if (app.getAttributeNS(ns, "allowBackup") != "false") problems += "allowBackup must be false"
        if (app.getAttributeNS(ns, "usesCleartextTraffic") != "false") problems += "usesCleartextTraffic must be false"
        if (release.get() && app.getAttributeNS(ns, "debuggable") == "true") problems += "a release build must not be debuggable"

        if (problems.isNotEmpty()) throw GradleException("Manifest check failed:\n" + problems.joinToString("\n") { "  - $it" })
        report.get().asFile.writeText("permissions: $asked\nexported: $exported\n")
    }
}

androidComponents {
    onVariants { variant ->
        val cap = variant.name.replaceFirstChar { it.uppercase() }
        val check = tasks.register<CheckManifest>("verify${cap}Promises") {
            group = "verification"
            description = "Fails the build if the ${variant.name} manifest asks for more than Monocal promises."
            manifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
            release.set(variant.buildType == "release")
            report.set(layout.buildDirectory.file("reports/manifest-check/${variant.name}.txt"))
        }
        // package* is the task that actually makes an APK, so nothing installable skips the check.
        tasks.matching { it.name == "package$cap" || it.name == "assemble$cap" || it.name == "check" }.configureEach { dependsOn(check) }
    }
}
