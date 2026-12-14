pluginManagement {
    repositories {
        maven("https://maven.aliyun.com/repository/google") {
            name = "GoogleMavenMirror"
            content {
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.google.testing.platform")
            }
        }
        mavenCentral()
        google()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven("https://maven.aliyun.com/repository/google") {
            name = "GoogleMavenMirror"
            content {
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.google.testing.platform")
            }
        }
        mavenCentral()
        google()
    }
}

rootProject.name = "GPlusMessageBridge"
include(":tvagent", ":mobile")
