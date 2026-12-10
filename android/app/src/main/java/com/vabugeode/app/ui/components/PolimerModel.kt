package com.vabugeode.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private const val INITIAL_YAW = -.33f
private const val INITIAL_PITCH = -.48f

@Composable
internal fun PolimerModel(modifier: Modifier = Modifier) {
    var yaw by rememberSaveable { mutableFloatStateOf(INITIAL_YAW) }
    var pitch by rememberSaveable { mutableFloatStateOf(INITIAL_PITCH) }
    val glow = Palette.Geo
    Canvas(
        modifier.semantics {
            contentDescription = "Вращаемая 3D-модель устройства ПОЛИМЕР"
            customActions = listOf(
                CustomAccessibilityAction("Повернуть влево") { yaw -= .55f; true },
                CustomAccessibilityAction("Повернуть вправо") { yaw += .55f; true },
                CustomAccessibilityAction("Вернуть исходный ракурс") { yaw = INITIAL_YAW; pitch = INITIAL_PITCH; true },
            )
        }.pointerInput(Unit) {
            detectDragGestures { change, delta ->
                change.consume()
                yaw = (yaw + delta.x / 85.dp.toPx()) % (2 * PI).toFloat()
                pitch = (pitch + delta.y / 115.dp.toPx()).coerceIn(-1.25f, 1.25f)
            }
        },
    ) {
        val scale = size.minDimension / 3.55f
        val origin = center + Offset(-.02f * scale, .26f * scale)
        drawCircle(
            Brush.radialGradient(listOf(glow.copy(alpha = .11f), Color.Transparent), center = center, radius = scale * 1.75f),
            radius = scale * 1.75f,
        )
        val shadowTop = origin + Offset(-1.32f * scale, 1.16f * scale)
        val shadowSize = Size(2.64f * scale, .43f * scale)
        drawOval(
            Brush.radialGradient(
                listOf(Color.Black.copy(alpha = .57f), Color.Transparent),
                center = shadowTop + Offset(shadowSize.width / 2, shadowSize.height / 2),
                radius = shadowSize.width / 2,
            ),
            topLeft = shadowTop, size = shadowSize, alpha = .32f,
        )

        val sinYaw = sin(yaw)
        val cosYaw = cos(yaw)
        val sinPitch = sin(pitch)
        val cosPitch = cos(pitch)
        // Roll gives the housing a readable initial silhouette even when viewed straight on.
        val sinRoll = sin(.12f)
        val cosRoll = cos(.12f)
        fun view(p: ModelPoint): ModelPoint {
            val x = p.x * cosYaw + p.z * sinYaw
            val z = p.z * cosYaw - p.x * sinYaw
            val y = p.y * cosPitch + z * sinPitch
            return ModelPoint(x * cosRoll - y * sinRoll, y * cosRoll + x * sinRoll, z * cosPitch - p.y * sinPitch)
        }

        fun project(face: ModelFace): ProjectedFace? {
            val normal = view(face.normal)
            if (normal.z <= .001f) return null
            val points = face.points.map(::view)
            val direction = -.40f * normal.x - .55f * normal.y + .73f * normal.z
            val light = if (face.lit) .57f + .43f * direction.coerceAtLeast(0f) else 1f
            val color = face.color
            return ProjectedFace(points, points.sumOf { it.z.toDouble() } / points.size,
                Color(color.red * light, color.green * light, color.blue * light))
        }
        val faces = polimerMesh.mapNotNull(::project).sortedBy { it.depth } +
            polimerFaceDetails.mapNotNull(::project)

        val path = Path()
        for (face in faces) {
            path.reset()
            face.points.forEachIndexed { index, p ->
                val perspective = 8f / (8f - p.z)
                val screen = origin + Offset(p.x, p.y) * (scale * perspective)
                if (index == 0) path.moveTo(screen.x, screen.y) else path.lineTo(screen.x, screen.y)
            }
            path.close()
            drawPath(path, face.color)
        }
    }
}

private data class ModelPoint(val x: Float, val y: Float, val z: Float) {
    operator fun minus(other: ModelPoint) = ModelPoint(x - other.x, y - other.y, z - other.z)
    fun normalTo(other: ModelPoint): ModelPoint {
        val nx = y * other.z - z * other.y
        val ny = z * other.x - x * other.z
        val nz = x * other.y - y * other.x
        val length = sqrt(nx * nx + ny * ny + nz * nz)
        return ModelPoint(nx / length, ny / length, nz / length)
    }
}

private class ModelFace(val points: List<ModelPoint>, val color: Color, val lit: Boolean = true) {
    val normal = (points[1] - points[0]).normalTo(points.last() - points[0])
}

private data class ProjectedFace(val points: List<ModelPoint>, val depth: Double, val color: Color)

private fun roundedFace(x: Float, y: Float, z: Float, halfWidth: Float, halfHeight: Float, radius: Float) =
    (0..3).flatMap { corner ->
        val cx = x + (if (corner == 0 || corner == 3) 1 else -1) * (halfWidth - radius)
        val cy = y + (if (corner < 2) 1 else -1) * (halfHeight - radius)
        (0..5).map { segment ->
            val angle = (PI / 2 * (corner + segment / 5.0)).toFloat()
            ModelPoint(cx + radius * cos(angle), cy + radius * sin(angle), z)
        }
    }

private fun MutableList<ModelFace>.walls(back: List<ModelPoint>, front: List<ModelPoint>, color: Color) {
    for (i in back.indices) {
        val next = (i + 1) % back.size
        add(ModelFace(listOf(back[i], back[next], front[next], front[i]), color))
    }
}

private fun MutableList<ModelFace>.extrude(rings: List<List<ModelPoint>>, color: Color) {
    add(ModelFace(rings.first().asReversed(), color))
    rings.zipWithNext().forEach { (back, front) -> walls(back, front, color) }
    add(ModelFace(rings.last(), color))
}

private fun MutableList<ModelFace>.trace(color: Color, width: Float, vararg points: Pair<Float, Float>) {
    points.asList().zipWithNext().forEach { (a, b) ->
        val dx = b.first - a.first
        val dy = b.second - a.second
        val scale = width / (2 * sqrt(dx * dx + dy * dy))
        val x = -dy * scale
        val y = dx * scale
        add(ModelFace(listOf(
            ModelPoint(a.first - x, a.second - y, .434f), ModelPoint(b.first - x, b.second - y, .434f),
            ModelPoint(b.first + x, b.second + y, .434f), ModelPoint(a.first + x, a.second + y, .434f),
        ), color, lit = false))
    }
}

private val polimerMesh = buildList {
    val orange = Color(0xFFE66824)
    val darkOrange = Color(0xFFAC451B)
    val metal = Color(0xFFB8B8BC)
    // The carabiner is an elliptical tube in the same model space as the case.
    val carabiner = (0..39).map { step ->
        val angle = step * (2 * PI / 40).toFloat()
        val radialX = cos(angle)
        val radialY = sin(angle)
        (0..7).map { side ->
            val ring = side * (2 * PI / 8).toFloat()
            val x = (.30f + .062f * cos(ring)) * radialX
            val y = (.53f + .062f * cos(ring)) * radialY
            ModelPoint(.94f + .80f * x - .60f * y, -1.30f + .60f * x + .80f * y, -.12f + .062f * sin(ring))
        }.asReversed()
    }
    carabiner.indices.forEach { walls(carabiner[it], carabiner[(it + 1) % carabiner.size], metal) }

    fun shell(z: Float, inset: Float = 0f) = roundedFace(0f, 0f, z, 1.06f - inset, .97f - inset, .25f - inset / 2)
    extrude(listOf(shell(-.31f, .09f), shell(-.24f), shell(-.07f), shell(-.042f, .025f)), darkOrange)
    extrude(listOf(shell(-.042f, .045f), shell(.004f, .045f)), Color(0xFF5F2718))
    extrude(listOf(shell(.004f, .022f), shell(.04f), shell(.28f), shell(.405f, .075f)), orange)

    for (x in listOf(-.36f, .36f)) {
        fun button(y: Float, r: Float) = roundedFace(x, .12f, y, r, r, r - .001f)
            .map { ModelPoint(it.x, it.z, -it.y + .24f) }
        extrude(listOf(button(.947f, .132f), button(1.015f, .125f), button(1.043f, .100f)), metal)
    }
}

private val polimerFaceDetails = buildList {
    val metal = Color(0xFFB8B8BC)
    val glassFrame = roundedFace(0f, -.06f, .417f, .72f, .51f, .115f)
    val glass = roundedFace(0f, -.06f, .429f, .655f, .447f, .08f)
    add(ModelFace(glassFrame, Color(0xFF422822)))
    add(ModelFace(glass, Color(0xFF102639), lit = false))
    val screen = Color(0xFF9BDDFF)
    trace(screen, .015f, -.54f to .27f, -.31f to .23f, -.11f to .27f, .062f to .09f,
        .21f to .18f, .35f to .065f, .55f to .25f)
    trace(screen, .014f, -.54f to .30f, .55f to .30f)
    trace(screen, .017f, -.41f to -.22f, -.27f to -.36f, -.15f to -.24f, -.29f to -.10f, -.41f to -.22f)
    trace(screen, .017f, -.29f to -.10f, -.19f to 0f)
    trace(screen, .017f, -.48f to -.13f, -.39f to -.04f, -.30f to -.13f)
    for (i in 0..3) {
        val x = .27f + i * .08f
        trace(screen, .032f, x to -.10f, x to (-.16f - i * .055f))
    }

    for (x in listOf(-.80f, .80f)) for (y in listOf(-.69f, .69f)) {
        add(ModelFace(roundedFace(x, y, .411f, .093f, .093f, .092f), Color(0xFF64331D)))
        add(ModelFace(roundedFace(x, y, .420f, .069f, .069f, .068f), metal))
        add(ModelFace(roundedFace(x, y, .424f, .041f, .014f, .007f), Color(0xFF323943)))
    }
}
