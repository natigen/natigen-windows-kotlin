plugins { kotlin("multiplatform") }
kotlin {
    mingwX64 { binaries.executable { entryPoint = "dev.natigen.windows.sample.main" } }
    sourceSets.mingwX64Main.dependencies {
        implementation(project(":toolhelp"))
        implementation(project(":psapi"))
    }
}
