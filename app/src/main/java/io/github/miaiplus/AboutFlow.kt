package io.github.miaiplus

import android.graphics.RuntimeShader
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.cos
import kotlin.math.sin

// The two components of a unit circle drive every layer. No linear time, even in the
// distortion, so both the image and its velocity agree at the end of a revolution.
internal fun RuntimeShader.setAboutPhase(phase: Float) {
    setFloatUniform("orbit", cos(phase), sin(phase))
}

internal fun aboutShader(dark: Boolean) = RuntimeShader(FlowSource).apply {
    setFloatUniform("dark", if (dark) 1f else 0f)
}

@Composable
internal fun AboutBackdrop(scroll: ScrollState, dark: Boolean, phase: State<Float>) {
    val shader = remember(dark) { aboutShader(dark) }
    Spacer(Modifier.fillMaxSize().graphicsLayer().drawWithCache {
        shader.setFloatUniform("resolution", size.width, size.height)
        val brush = ShaderBrush(shader)
        onDrawBehind {
            val alpha = (1f - scroll.value / (size.height * 0.45f)).coerceIn(0f, 1f)
            if (alpha > 0f) {
                shader.setAboutPhase(phase.value)
                drawRect(brush, alpha = alpha)
            }
        }
    })
}

// Only tint the existing logo and lettering, not the version or the rest of the page.
internal fun Modifier.flowAccent(dark: Boolean, phase: State<Float>) =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
        val pink = if (dark) Color(0xFFD48BDF) else Color(0xFF993FB0)
        val right = Brush.horizontalGradient(listOf(Color.Transparent, pink))
        val left = Brush.horizontalGradient(listOf(pink, Color.Transparent))
        onDrawWithContent {
            drawContent()
            val t = phase.value
            val strength = 0.5f + 0.5f * cos(t)
            drawRect(right, alpha = strength, blendMode = BlendMode.SrcAtop)
            drawRect(left, alpha = (0.4f + 0.4f * sin(t * 2f - 0.9f)) * strength, blendMode = BlendMode.SrcAtop)
        }
    }

private const val FlowSource = """
    uniform float2 resolution;
    uniform float2 orbit;
    uniform float dark;

    half4 main(float2 coord) {
        float2 uv = coord / resolution;
        float c = orbit.x, s = orbit.y;
        float c2 = c*c - s*s, s2 = 2.0*s*c;
        float x = (uv.x - 0.5) * min(1.5, resolution.x / resolution.y * 1.45);
        float y = uv.y;

        // A broad blue current lifts and sinks beneath the card. Its edge bends
        // independently of the smaller plume rather than translating the whole mesh.
        float bend = x * (0.16*c2 + 0.24*s) + (x*x - 0.08) * 0.55*s2;
        float depth = 0.97 + 0.26*c + 0.12*s + bend;
        float blue = 1.0 - smoothstep(depth - 0.50, depth + 0.22, y);
        float side = x + 0.14*c + 0.16*s2 + (y - 0.45) * 0.32*s;
        blue *= 1.0 - 0.76*smoothstep(0.22, 0.73, abs(side));
        float glow = 1.0 - smoothstep(0.0, 0.78, y + 0.18*side);
        float3 ocean = mix(float3(0.016, 0.088, 0.35), float3(0.11, 0.15, 0.38), glow);
        ocean += float3(0.008, 0.026, 0.0) * glow * (0.5 - 0.5*c);
        float3 color = mix(float3(0.78, 0.86, 1.0), ocean, dark);
        color = mix(float3(0.975) * (1.0 - dark), color, blue);

        // Warp in screen space, then taper the warm color out before the device card.
        float2 p = float2(x - 0.19*c - 0.09*s2, y - 0.19 - 0.09*c2 + 0.07*s);
        p.x += p.y * (0.48*s - 0.28*c2) + p.y*p.y * (0.8*c + 0.3*s2);
        p.y += p.x * (0.18*c + 0.22*s2) + p.x*p.x * (0.44*s - 0.3*c2);
        p *= float2(1.95 + 0.34*c2, 1.48 + 0.35*s2);
        float plume = max(0.0, 1.0 - dot(p,p));
        plume *= plume * (0.54 + 0.40*c + 0.16*s) * (1.0 - smoothstep(0.32, 0.66, y));
        float3 violet = mix(float3(1.0, 0.83, 0.94), float3(0.266, 0.125, 0.303), dark);
        return half4(mix(color, violet, plume), 1.0);
    }
"""
