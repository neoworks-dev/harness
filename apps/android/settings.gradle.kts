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
