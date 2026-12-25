plugins {
    application
    id("org.openjfx.javafxplugin") version "0.1.0"
}

group = "com.portablecreator.stratumchroma"

java {
    toolchain { languageVersion = JavaLanguageVersion.of(27) }
}

repositories { mavenCentral() }

javafx {
    version = "27.0.1"
    modules("javafx.controls")
}

dependencies {
    implementation(project(":chroma-services"))
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// OpenCV 5.0's native library, as chroma-core's tests find it (OPENCV_JAVA_DIR).
val opencvDir = providers.gradleProperty("opencv.java.dir").orElse(providers.environmentVariable("OPENCV_JAVA_DIR")).orNull
tasks.test {
    useJUnitPlatform()
    // the editor's test runs the pipeline: OpenCV as the services' tests find it
    if (opencvDir != null) {
        val native = listOf("$opencvDir/x64", opencvDir).map(::file).first { d -> d.listFiles()?.any { it.name.contains("opencv_java500") } == true }
        jvmArgs("--enable-native-access=ALL-UNNAMED", "-Djava.library.path=${native.absolutePath}")
    }
}

application {
    mainClass = "com.portablecreator.stratumchroma.app.App"
    // HeaderBar and StageStyle.EXTENDED (the title bar with the native caption buttons) are a JavaFX preview.
    applicationDefaultJvmArgs = listOf("--enable-native-access=ALL-UNNAMED,javafx.graphics", "-Djavafx.enablePreview=true", "-Djavafx.suppressPreviewWarning=true", "-XX:+UseSerialGC", "-Xms16m", "-Xmx1g", "-XX:-ShrinkHeapInSteps", "-Xmn12m", "-XX:MinHeapFreeRatio=5", "-XX:MaxHeapFreeRatio=20")
}

tasks.named<JavaExec>("run") {
    if (opencvDir != null) {
        val native = listOf("$opencvDir/x64", opencvDir).map(::file).first { d -> d.listFiles()?.any { it.name.contains("opencv_java500") } == true }
        jvmArgs("-Djava.library.path=${native.absolutePath}")
    }
}
