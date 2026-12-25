plugins {
    `java-library`
}

group = "com.portablecreator.stratumchroma"

java {
    toolchain { languageVersion = JavaLanguageVersion.of(27) }
}

repositories { mavenCentral() }

// OpenCV 5.0, the version the golden fixtures were recorded with (OpenCV.js 5.0, #163). It is on no Maven repository: point
// OPENCV_JAVA_DIR (or -Popencv.java.dir) at a folder holding opencv-500.jar and its native library,
// beside it or in x64/ (the Windows release's build/java). Linux, macOS and Windows ARM64 build it from source (java/opencv/build-linux.sh for Linux) with
// Java bindings (#166).
val opencvDir = providers.gradleProperty("opencv.java.dir").orElse(providers.environmentVariable("OPENCV_JAVA_DIR")).orNull
    ?: throw GradleException("Set OPENCV_JAVA_DIR (or -Popencv.java.dir) to OpenCV 5.0's Java folder: opencv-500.jar and its native library")
val opencvJar = file("$opencvDir/opencv-500.jar")
val opencvNative = listOf("$opencvDir/x64", opencvDir).map(::file).first { d -> d.listFiles()?.any { it.name.contains("opencv_java500") } == true }

dependencies {
    // Pinned (#162): golden/tolerances.json is measured against it.
    implementation(files(opencvJar))
    // Project files (project.ts) and the golden fixtures map onto the records through it.
    api("com.fasterxml.jackson.core:jackson-databind:2.23.0")

    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
    systemProperty("golden.dir", rootProject.file("golden").absolutePath)
    jvmArgs("--enable-native-access=ALL-UNNAMED", "-Djava.library.path=${opencvNative.absolutePath}")
    // -Pgolden.allowRed reports without failing the build.
    ignoreFailures = providers.gradleProperty("golden.allowRed").isPresent
    // -Pgolden.rerecord=fn,fn rewrites those fixtures from the port before replaying (GoldenTest).
    providers.gradleProperty("golden.rerecord").orNull?.let { systemProperty("golden.rerecord", it); outputs.upToDateWhen { false } }
    testLogging { events("failed"); showStandardStreams = true }
}
