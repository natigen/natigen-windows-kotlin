pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }
dependencyResolutionManagement { repositories { mavenCentral() } }
rootProject.name = "windows-kmp-bindings"
include(":toolhelp", ":psapi", ":sample")
