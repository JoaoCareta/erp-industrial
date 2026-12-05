plugins { `kotlin-dsl` }

// No projeto, e não no settings: o espelho do Maven Central que o CI injeta é repositório de projeto e,
// presente, faz o Gradle ignorar os repositórios do settings.
repositories { gradlePluginPortal() }

dependencyLocking { lockAllConfigurations() }

/** O artefato do plugin, pelo marcador `<id>:<id>.gradle.plugin`, com a versão do catálogo. */
fun plugin(alias: Provider<PluginDependency>) = alias.map { "${it.pluginId}:${it.pluginId}.gradle.plugin:${it.version}" }

dependencies {
    implementation(plugin(libs.plugins.kotlin.jvm))
    implementation(plugin(libs.plugins.kotlin.spring))
    implementation(plugin(libs.plugins.ktlint))
    implementation(plugin(libs.plugins.detekt))
    implementation(plugin(libs.plugins.pitest))
}
