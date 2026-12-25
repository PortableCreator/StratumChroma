// Build-time tools, never shipped (package.sh jlinks chroma-app alone): :tools:icon renders the icons,
// :tools:tokens generates the JavaFX app's tokens from design/tokens.json. They replace Electron 0.4.0's
// npm run icon and npm run tokens:javafx.
plugins {
    java
    id("org.openjfx.javafxplugin") version "0.1.0"
}

java {
    toolchain { languageVersion = JavaLanguageVersion.of(27) }
}

repositories { mavenCentral() }

// javafx.web (WebKit) draws the SVGs' text and gradients, which SVGPath cannot. Here only.
javafx {
    version = "27.0.1"
    modules("javafx.web")
}

dependencies {
    implementation("com.fasterxml.jackson.core:jackson-databind:2.23.0") // the version chroma-core uses
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

val repo = rootProject.projectDir.parentFile.absolutePath

tasks.register<JavaExec>("icon") {
    description = "Renders chroma-app/icons/icon.svg and sample.svg into the app's icons (re-run after editing either)"
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "com.portablecreator.stratumchroma.tools.MakeIcon"
    args(repo)
    // Software rendering and greyscale text: the same pixels on any GPU, no colour fringes on a clear background.
    jvmArgs("--enable-native-access=ALL-UNNAMED", "-Dprism.order=sw", "-Dprism.lcdtext=false")
}

tasks.register<JavaExec>("tokens") {
    description = "Generates the JavaFX app's tokens.css and Tokens.java from design/tokens.json"
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "com.portablecreator.stratumchroma.tools.TokensJavafx"
    args(repo)
}

tasks.test {
    useJUnitPlatform()
    systemProperty("repo", repo)
}
