package com.audnext.reader.feature

import android.graphics.RenderEffect as AndroidEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.unit.IntSize

/** The shader sees only the background crop. Text and tap targets are drawn separately. */
@RequiresApi(31)
internal object GlassOptics {
    fun create(
        size: IntSize,
        inset: Int,
        radius: Float,
        blur: Float,
        depth: Float,
        zoom: Float,
        jacket: Boolean = false,
    ): RenderEffect? {
        val frost =
            if (blur > 0f) AndroidEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP)
            else null
        val result =
            if (Build.VERSION.SDK_INT >= 33) {
                val effect = Refractor.lens(size, inset, radius, depth, zoom, jacket)
                when {
                    effect == null -> frost
                    frost == null -> effect
                    else -> AndroidEffect.createChainEffect(effect, frost)
                }
            } else frost
        return result?.asComposeRenderEffect()
    }
}

@RequiresApi(33)
private object Refractor {
    // Signed distance to a rounded rectangle and its outward normal. Model a flat
    // centre with a circular shoulder. Snell's law gives the bent ray in glass
    // (n = 1.48). A small red/blue split is only visible along the steepest rim.
    private const val OPTICS =
        """
        uniform shader behind;
        uniform float2 halfSize;
        uniform float inset;
        uniform float corner;
        uniform float depth;
        uniform float zoom;
        uniform float jacket;

        half4 main(float2 pixel) {
            float2 p = pixel - inset - halfSize;
            float2 q = abs(p) - (halfSize - corner);
            float2 outside = max(q, float2(0.0));
            float len = length(outside);
            float inside = max(0.0, corner - len - min(max(q.x, q.y), 0.0));
            float2 axes = q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0);
            float2 normal = sign(p) * (len > 0.0001 ? outside / max(len, 0.0001) : axes);
            float side = min(halfSize.x, halfSize.y);
            // An album sleeve returns rays from the adjacent print. The centre
            // is unmodified, including its lettering and original saturation.
            float bevel = max(1.0, min(corner, side * 0.68));
            if (jacket > 0.5) {
                bevel = max(1.0, min(depth * 1.42, side * 0.068));
                if (inside >= bevel) return behind.eval(pixel);
            }
            float sine = clamp(1.0 - inside / bevel, 0.0, 0.999);
            float cosine = sqrt(1.0 - sine * sine);
            float transmitted = sine / 1.48;
            float through = sqrt(1.0 - transmitted * transmitted);
            float angleSin = sine * through - cosine * transmitted;
            float angleCos = cosine * through + sine * transmitted;
            float bend = angleSin / max(0.05, angleCos);
            float2 ray = normal * bend * min(depth, side * 0.56) * (0.78 + 0.22 * cosine);
            float2 at = pixel - p * zoom - ray;
            half4 light = behind.eval(at);
            float2 dispersion = ray * 0.047;
            light.r = behind.eval(at + dispersion).r;
            light.b = behind.eval(at - dispersion).b;
            half luma = dot(light.rgb, half3(0.2126, 0.7152, 0.0722));
            if (jacket < 0.5) {
                light.rgb = clamp(mix(half3(luma), light.rgb, 1.20), half3(0.0), half3(light.a));
            }

            // Two soft lights reflect from opposite sides of the curved shoulder.
            // The caustic sits inside the rim, separate from the fine surface stroke.
            float cosineLight = dot(normal, float2(-0.56, -0.828));
            float reflected = abs(cosineLight) * sine;
            float sparkle = smoothstep(0.35, 0.98, reflected);
            float band = smoothstep(0.58, 0.98, sine);
            float highlight = sparkle * sparkle * 0.36 + band * 0.068;
            float back = smoothstep(0.32, 0.74, sine) * (1.0 - band);
            light.rgb = mix(light.rgb * (1.0 - 0.068 * back), half3(light.a), highlight);
            return light;
        }
    """

    // Effect construction snapshots its uniforms. Compile the program once per process
    // and configure successive instances only from Compose's UI thread.
    private val program by lazy(LazyThreadSafetyMode.NONE) { RuntimeShader(OPTICS) }
    private var failed = false

    fun lens(
        size: IntSize,
        inset: Int,
        radius: Float,
        depth: Float,
        zoom: Float,
        jacket: Boolean,
    ): AndroidEffect? {
        if (failed) return null
        return try {
            val shader = program
            shader.setFloatUniform("halfSize", size.width / 2f, size.height / 2f)
            shader.setFloatUniform("inset", inset.toFloat())
            shader.setFloatUniform("corner", radius)
            shader.setFloatUniform("depth", depth)
            shader.setFloatUniform("zoom", zoom)
            shader.setFloatUniform("jacket", if (jacket) 1f else 0f)
            AndroidEffect.createRuntimeShaderEffect(shader, "behind")
        } catch (error: IllegalArgumentException) {
            // Some vendor shader compilers reject valid AGSL. Preserve the live blur in that case.
            failed = true
            android.util.Log.w("AudnextGlass", "Refraction unavailable, using blur", error)
            null
        }
    }
}
