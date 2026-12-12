import groovy.json.JsonSlurper
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

plugins {
    kotlin("multiplatform") version "2.5.0" apply false
}
allprojects {
    group = "dev.natigen.windows"
    version = "0.1.0-mingw-w64-7.0.0"
}
val moduleCatalog = file("tools/modules.json")
val generatedModules = (JsonSlurper().parse(moduleCatalog) as Map<*, *>).keys
subprojects {
    if (name in generatedModules) {
        val module = name
        pluginManager.withPlugin("org.jetbrains.kotlin.multiplatform") {
            val definition = layout.buildDirectory.file("generated/$module.def")
            val natigenKotlin = providers.gradleProperty("natigenKotlin").orElse("natigen-kotlin")
            val generateDefinition = tasks.register<Exec>("generateDefinition") {
                workingDir(rootProject.projectDir)
                inputs.files(rootProject.file("tools/generate_module.py"), moduleCatalog)
                inputs.property("natigenKotlin", natigenKotlin)
                outputs.file(definition)
                // The sysroot can change under ~/.konan; never reuse a stale definition.
                outputs.upToDateWhen { false }
                commandLine("python3", "tools/generate_module.py", "--module", module, "--natigen-kotlin", natigenKotlin.get(), "--check", "--output", definition.get().asFile.absolutePath)
            }
            extensions.configure<KotlinMultiplatformExtension> {
                mingwX64 {
                    compilations.getByName("main") {
                        cinterops.create(module) { definitionFile.set(definition) }
                    }
                }
            }
            tasks.named("cinterop${module.replaceFirstChar { it.uppercase() }}MingwX64") { dependsOn(generateDefinition) }
        }
    }
}
