import java.util.Properties

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

val localProps = Properties().apply {
    val f = file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val gprUser: String = localProps.getProperty("gpr.user")
    ?: System.getenv("GPR_USER")
    ?: ""
val gprKey: String = localProps.getProperty("gpr.key")
    ?: System.getenv("GPR_KEY")
    ?: ""

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
        listOf(
            "https://maven.pkg.github.com/tribalfs/oneui-design",
            "https://maven.pkg.github.com/tribalfs/sesl-androidx",
            "https://maven.pkg.github.com/tribalfs/sesl-material-components-android"
        ).forEach { repoUrl ->
            maven {
                url = uri(repoUrl)
                if (gprUser.isNotEmpty() && gprKey.isNotEmpty()) {
                    credentials {
                        username = gprUser
                        password = gprKey
                    }
                }
            }
        }
    }
}

rootProject.name = "oho-plus-rebuild"
include(":core", ":hidden-api", ":rom", ":engine", ":app")
