plugins {
    `java-library`
}

group = "com.portablecreator.stratumchroma"

java {
    toolchain { languageVersion = JavaLanguageVersion.of(27) }
}

repositories { mavenCentral() }

// The app's state (#164 3b): the port of Electron 0.4.0's src/state/store.ts (tag v0.4.0), with no UI toolkit, so it is tested headless.
dependencies {
    api(project(":chroma-core"))

    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// OpenCV 5.0's native library, as chroma-core's tests find it (OPENCV_JAVA_DIR): the tests run the pipeline.
val opencvDir = providers.gradleProperty("opencv.java.dir").orElse(providers.environmentVariable("OPENCV_JAVA_DIR")).orNull
    ?: throw GradleException("Set OPENCV_JAVA_DIR (or -Popencv.java.dir) to OpenCV 5.0's Java folder: opencv-500.jar and its native library")
val opencvNative = listOf("$opencvDir/x64", opencvDir).map(::file).first { d -> d.listFiles()?.any { it.name.contains("opencv_java500") } == true }

tasks.test {
    useJUnitPlatform()
    jvmArgs("--enable-native-access=ALL-UNNAMED", "-Djava.library.path=${opencvNative.absolutePath}")
    testLogging { events("failed"); showStandardStreams = true }
}
