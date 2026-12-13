plugins { kotlin("multiplatform") }
kotlin {
    mingwX64 { binaries.executable { entryPoint = "dev.natigen.windows.integration.main" } }
    sourceSets.mingwX64Main.dependencies {
        implementation(project(":toolhelp"))
        implementation(project(":psapi"))
        implementation(project(":iphlpapi"))
        implementation(project(":wtsapi"))
        implementation(project(":userenv"))
        implementation(project(":powrprof"))
        implementation(project(":pdh"))
        implementation(project(":sddl"))
        implementation(project(":aclapi"))
        implementation(project(":winevt"))
    }
}
