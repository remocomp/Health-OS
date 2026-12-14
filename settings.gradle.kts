pluginManagement {
    repositories {
        google()
        maven("https://repo1.maven.org/maven2/")
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenLocal { content { includeGroup("org.robolectric") } }
        google()
        maven("https://repo1.maven.org/maven2/")
    }
}
rootProject.name = "HealthOS"
include(":core", ":app")
