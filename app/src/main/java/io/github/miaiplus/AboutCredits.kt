package io.github.miaiplus

internal data class AboutCredit(
    val name: String,
    val author: String,
    val license: String,
    val url: String,
)

internal val aboutCredits = listOf(
    AboutCredit("Miuix", "compose-miuix-ui contributors", "Apache-2.0", "https://github.com/compose-miuix-ui/miuix"),
    AboutCredit("Jetpack Compose", "Android Open Source Project", "Apache-2.0", "https://developer.android.com/compose"),
    AboutCredit("AndroidX", "Android Open Source Project", "Apache-2.0", "https://developer.android.com/jetpack/androidx"),
    AboutCredit("Kotlin", "JetBrains", "Apache-2.0", "https://github.com/JetBrains/kotlin"),
    AboutCredit("kotlinx.coroutines", "JetBrains", "Apache-2.0", "https://github.com/Kotlin/kotlinx.coroutines"),
    AboutCredit("libxposed API", "libxposed contributors", "Apache-2.0", "https://github.com/libxposed/api"),
    AboutCredit("libxposed Service", "libxposed contributors", "Apache-2.0", "https://github.com/libxposed/service"),
    AboutCredit("Open-AutoGLM", "zai-org", "Apache-2.0", "https://github.com/zai-org/Open-AutoGLM"),
    AboutCredit("Termux MCP", "termuxgpt", "AGPL-3.0", "https://github.com/termuxgpt/termux-mcp"),
    AboutCredit("models.dev", "models.dev contributors", "MIT", "https://github.com/anomalyco/models.dev"),
)
