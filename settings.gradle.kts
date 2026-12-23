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

// The KMP Agent Runtime (MIT, https://github.com/NoHarry/kmp-agent-runtime) is cloned here by CI at the
// pinned commit; it is gitignored and provides cc.noharry:agent-runtime and cc.noharry:agent-kit.
includeBuild("third_party/kmp-agent-runtime")

rootProject.name = "ai-shop-manager"
include(":app")
include(":core")
include(":data")
include(":agent")
include(":ui")
include(":feature")
include(":composition")
include(":nav")
