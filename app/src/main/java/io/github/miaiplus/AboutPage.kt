package io.github.miaiplus

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val AuthorUrl = "https://github.com/astoHu1"
private const val ProjectUrl = "$AuthorUrl/MiAIPlus"
private const val WebsiteUrl = "https://astohu1.github.io/MiAIPlus/"

@Composable
internal fun AboutPage(nav: Navigation) {
    val scroll = rememberScrollState()
    val dark = isSystemInDarkTheme()
    val phase = rememberInfiniteTransition(label = "about-fluid").animateFloat(
        initialValue = 0f, targetValue = (Math.PI * 2.0).toFloat(),
        animationSpec = infiniteRepeatable(tween(18_000, easing = LinearEasing), RepeatMode.Restart),
        label = "fluid-phase",
    )
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        AboutBackdrop(scroll, dark, phase)
        Column(Modifier.widthIn(max = 680.dp).fillMaxSize()) {
            Box(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                .heightIn(min = 52.dp), contentAlignment = Alignment.Center) {
                Text(Route.About.title, style = MiuixTheme.textStyles.title4,
                    modifier = Modifier.graphicsLayer {
                        alpha = ((scroll.value - 100.dp.toPx()) / 72.dp.toPx()).coerceIn(0f, 1f)
                    })
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val firstScreen = maxHeight - 12.dp
                Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(bottom = 16.dp)) {
                    // Let the header absorb spare space, not the card. Both can grow with large text.
                    Column(Modifier.fillMaxWidth().heightIn(min = firstScreen)) {
                        Spacer(Modifier.weight(0.32f))
                        AboutBrand(dark, phase)
                        Spacer(Modifier.weight(0.68f))
                        DeviceCard(dark)
                    }
                    ProjectLinks(nav)
                }
            }
        }
    }
}

@Composable
private fun AboutBrand(dark: Boolean, phase: State<Float>) {
    val blue = if (dark) Color(0xFF7C8BF6) else Color(0xFF405FD8)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(90.dp), contentAlignment = Alignment.Center) {
            Spacer(Modifier.matchParentSize().clip(RoundedCornerShape(26)).flowAccent(dark, phase).background(blue))
            Icon(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.requiredSize(134.dp),
                tint = if (dark) Color(0xFF1B1C52) else Color.White)
        }
        Spacer(Modifier.height(12.dp))
        BasicText("MiAIPlus", modifier = Modifier.flowAccent(dark, phase),
            style = TextStyle(color = blue, fontSize = 38.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center))
        Spacer(Modifier.height(16.dp))
        Text("${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) | ${BuildConfig.BUILD_TYPE}",
            style = MiuixTheme.textStyles.footnote1, textAlign = TextAlign.Center, maxLines = 2,
            color = MiuixTheme.colorScheme.onBackground.copy(alpha = 0.65f))
    }
}

// HyperOS publishes its product name separately from the regulatory model number.
private val marketName by lazy {
    sequenceOf("ro.product.marketname", "ro.product.odm.marketname").firstNotNullOfOrNull { key ->
        try {
            val process = ProcessBuilder("/system/bin/getprop", key).start()
            process.inputStream.bufferedReader().use { it.readLine()?.trim()?.ifBlank { null } }
        } catch (_: java.io.IOException) { null }
        catch (_: SecurityException) { null }
    } ?: Build.MODEL
}

private fun Context.assistantVersion(): String = try {
    packageManager.getPackageInfo(DiagnosticEnvironment.HOST, PackageManager.PackageInfoFlags.of(0L))
        .versionName?.takeIf { it.isNotBlank() } ?: "未知"
} catch (_: PackageManager.NameNotFoundException) { "未安装" }
catch (_: SecurityException) { "暂不可用" }

@Composable
private fun DeviceCard(dark: Boolean) {
    val context = LocalContext.current
    val details by produceState<Pair<String, String>?>(null, context) {
        value = withContext(Dispatchers.IO) { marketName to context.assistantVersion() }
    }
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = CardDefaults.defaultColors(
        color = Color.White.copy(alpha = if (dark) 0.14f else 0.72f),
        contentColor = MiuixTheme.colorScheme.onSurfaceContainer,
    )) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 20.dp)) {
            Text("设备信息", style = MiuixTheme.textStyles.title2)
            Spacer(Modifier.height(24.dp))
            DeviceField(details?.first ?: "—", "设备型号")
            Spacer(Modifier.height(12.dp))
            DeviceField("${Build.VERSION.INCREMENTAL} · Android ${Build.VERSION.RELEASE}", "系统版本")
            Spacer(Modifier.height(12.dp))
            DeviceField(details?.second ?: "—", "小爱版本")
        }
    }
}

@Composable
private fun DeviceField(value: String, label: String) {
    Text(value, style = MiuixTheme.textStyles.footnote1)
    Text(label, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}

@Composable
private fun ProjectLinks(nav: Navigation) {
    val context = LocalContext.current
    Spacer(Modifier.height(12.dp))
    Group {
        ArrowPreference(title = "Hu1", summary = "@astoHu1", onClick = { context.openLink(AuthorUrl) },
            startAction = {
                Image(painterResource(R.drawable.author_avatar), contentDescription = null,
                    modifier = Modifier.padding(end = 16.dp).size(52.dp).clip(CircleShape))
            })
    }
    Spacer(Modifier.height(12.dp))
    Group {
        ArrowPreference(title = "官方网站", onClick = { context.openLink(WebsiteUrl) })
        ArrowPreference(title = "版本发布", onClick = { context.openLink("$ProjectUrl/releases") })
        ArrowPreference(title = "问题反馈", onClick = { context.openLink("$ProjectUrl/issues") })
    }
    Section("其他") {
        ArrowPreference(title = "项目地址", summary = "本项目基于 Apache-2.0 协议开源",
            onClick = { context.openLink(ProjectUrl) })
        ArrowPreference(title = "引用", onClick = { nav.open(Route.Credits) })
        ArrowPreference(title = "帮助", onClick = { context.openLink("${WebsiteUrl}#faq") })
    }
    Spacer(Modifier.height(20.dp))
    Hint("© 2026 Hu1", centered = true)
}

@Composable
internal fun CreditsPage() {
    val context = LocalContext.current
    Group {
        Text("MiAIPlus 使用或参考了以下开源项目，感谢各位开发者的贡献。",
            modifier = Modifier.padding(16.dp), style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
    Section("开源项目") {
        aboutCredits.forEach { credit ->
            ArrowPreference(title = credit.name, summary = "${credit.author} | ${credit.license}",
                onClick = { context.openLink(credit.url) })
        }
    }
}

private fun Context.openLink(url: String) {
    try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    catch (_: Exception) { Toast.makeText(this, "无法打开链接", Toast.LENGTH_SHORT).show() }
}
