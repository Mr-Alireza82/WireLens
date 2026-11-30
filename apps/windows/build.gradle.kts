// The Windows app: Main.java, Windows-only bits and packaging. Everything is wired by di/dagger.
//
//   .\gradlew.bat :apps:windows:run                      start WireLens from the sources (development)
//   .\gradlew.bat :apps:windows:run --args="--demo"      ... with simulated payment traffic
//   .\gradlew.bat :apps:windows:packagePortable          release: build\dist\WireLens-<version>-windows-x64-portable.zip
//   .\gradlew.bat :apps:windows:packagePortableDebug     same app with a console window that shows the log
//
// The portable app bundles its own Java runtime, JavaFX, the SQLite driver and WinDivert (TCP handshakes in the
// network log; LGPLv3, see src/packaging/windivert/NOTICE.txt): the target PC needs nothing installed.
plugins {
    id("wirelens.java-conventions")
    application
    alias(libs.plugins.javafx)
}

javafx {
    version = libs.versions.javafx.get()
    modules("javafx.controls")
}

dependencies {
    implementation(project(":di:dagger"))
    implementation(project(":adapters:gui:javafx"))
    implementation(libs.jna) // switches the debug console to UTF-8 (Logging)
}

val mainClassName = "io.github.mralireza82.wirelens.app.windows.Main"
val appName = "WireLens"

application {
    mainClass = mainClassName
    applicationName = "wirelens"
    // JavaFX and the SQLite driver load native libraries; allowing it up front avoids JDK 24+ warnings.
    applicationDefaultJvmArgs = listOf("-Xmx1g", "--enable-native-access=ALL-UNNAMED,javafx.graphics")
}

/** WinDivert, unmodified (LGPLv3): the packet-capture driver behind the TCP handshake lines of the network log. */
val winDivertDir = layout.projectDirectory.dir("src/packaging/windivert")

tasks.named<JavaExec>("run") {
    systemProperty("wirelens.windivert", winDivertDir.asFile.absolutePath)
    systemProperties(System.getProperties().filterKeys { (it as String).startsWith("wirelens.") }
        .mapKeys { it.key as String })
}

// ------------------------------------------------------------------------------------------------ packaging

val iconsDir = layout.buildDirectory.dir("icons")
val jpackageInput = layout.buildDirectory.dir("jpackage/input")
val distDir = layout.buildDirectory.dir("dist")

/** Renders the logo (the same drawing the window uses) into wirelens.ico and PNGs. */
val exportIcons by tasks.registering(JavaExec::class) {
    group = "distribution"
    description = "Renders the WireLens icon into build/icons (wirelens.ico and PNGs)."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "io.github.mralireza82.wirelens.adapter.gui.javafx.IconExport"
    args(iconsDir.get().asFile.absolutePath)
    outputs.dir(iconsDir)
}

/** The app's jars for jpackage: JavaFX goes on the module path (its own folder), everything else on the class path. */
val prepareJpackageInput by tasks.registering(Sync::class) {
    group = "distribution"
    into(jpackageInput)
    from(tasks.jar)
    from(configurations.runtimeClasspath) {
        exclude("javafx-*.jar")
    }
    into("javafx") {
        from(configurations.runtimeClasspath) {
            include("javafx-*.jar")
        }
    }
    // jpackage copies the input folder into app\, so this ends up in app\windivert next to the jars.
    into("windivert") {
        from(winDivertDir)
    }
}

/** The JDK whose jpackage (and runtime) is used: -PpackagingJdk=D:\jvm\jdk-21 or the JDK running Gradle. */
val packagingJdk: String = (findProperty("packagingJdk") as String?) ?: System.getProperty("java.home")
val packagingJdkFeature: Int = file("$packagingJdk/release").readLines()
    .firstOrNull { it.startsWith("JAVA_VERSION=") }
    ?.substringAfter('"')?.substringBefore('.')?.substringBefore('"')?.toIntOrNull() ?: 21

fun registerAppImage(variant: String, console: Boolean) = tasks.register<Exec>("appImage" + variant.replaceFirstChar { it.uppercase() }) {
    group = "distribution"
    description = "Builds the portable $variant app image in build/dist/portable/$variant/$appName."
    dependsOn(prepareJpackageInput, exportIcons)
    val destination = distDir.get().dir("portable/$variant").asFile
    inputs.dir(jpackageInput)
    inputs.dir(iconsDir)
    outputs.dir(destination)
    doFirst { delete(destination) }
    val javaOptions = listOf(
        "-Xmx1g",
        "--module-path", "\$APPDIR\\javafx",
        "--add-modules", "javafx.controls",
        "--enable-native-access=ALL-UNNAMED,javafx.graphics",
    ) + (if (packagingJdkFeature >= 23) listOf("--sun-misc-unsafe-memory-access=allow") else emptyList()) +
        (if (console) listOf("-Dwirelens.logLevel=FINE") else emptyList())
    val arguments = mutableListOf(
        "$packagingJdk/bin/jpackage",
        "--type", "app-image",
        "--name", appName,
        "--app-version", project.version.toString(),
        "--vendor", "Mr-Alireza82",
        "--description", "WireLens: TCP relay and traffic inspector",
        "--icon", iconsDir.get().file("wirelens.ico").asFile.absolutePath,
        "--input", jpackageInput.get().asFile.absolutePath,
        "--main-jar", tasks.jar.get().archiveFileName.get(),
        "--main-class", mainClassName,
        "--dest", destination.absolutePath,
    )
    javaOptions.forEach { arguments += listOf("--java-options", it) }
    if (console) {
        arguments += "--win-console"
    }
    commandLine(arguments)
}

val appImageRelease = registerAppImage("release", console = false)
val appImageDebug = registerAppImage("debug", console = true)

val packagePortable by tasks.registering(Zip::class) {
    group = "distribution"
    description = "Release: a portable zip; unzip anywhere and run WireLens.exe (no Java needed)."
    dependsOn(appImageRelease)
    from(distDir.map { it.dir("portable/release") })
    archiveFileName = "$appName-${project.version}-windows-x64-portable.zip"
    destinationDirectory = distDir
}

val packagePortableDebug by tasks.registering(Zip::class) {
    group = "distribution"
    description = "Debug: the same portable app with a console window that shows the log."
    dependsOn(appImageDebug)
    from(distDir.map { it.dir("portable/debug") })
    archiveFileName = "$appName-${project.version}-windows-x64-portable-debug.zip"
    destinationDirectory = distDir
}
