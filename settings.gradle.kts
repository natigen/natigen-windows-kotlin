pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }
dependencyResolutionManagement { repositories { mavenCentral() } }
rootProject.name = "windows-kmp-bindings"
include(
    ":toolhelp", ":psapi",
    ":iphlpapi", ":wtsapi", ":userenv", ":powrprof", ":pdh", ":sddl", ":aclapi", ":winevt",
    ":sample", ":integration",
)
