// StratumChroma on Java 27 / JavaFX 27 (#159). Modules are added as their phase starts:
// chroma-core (#162, #163), chroma-services and chroma-app (#164); chroma-platform as its stage starts.
// tools: build-time generators (icons, tokens), never shipped (#166).
rootProject.name = "stratumchroma"

include("chroma-core", "chroma-services", "chroma-app", "tools")
