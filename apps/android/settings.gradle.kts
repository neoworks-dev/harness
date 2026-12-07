pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // JetBrains' JediTerm (taken under its Apache 2.0 option), for the terminal screen; nothing else from here.
        maven("https://packages.jetbrains.team/maven/p/ij/intellij-dependencies") {
            content { includeGroup("org.jetbrains.jediterm") }
        }
    }
}

rootProject.name = "neo"
include(":app")

// The neoworks design system (neoworks.dev/packages/ui-compose), next to this repository.
includeBuild("../../../neoworks.dev/packages/ui-compose") {
    dependencySubstitution {
        substitute(module("dev.neoworks:ui")).using(project(":ui"))
    }
}
