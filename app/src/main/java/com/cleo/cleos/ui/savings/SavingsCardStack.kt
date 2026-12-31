package com.cleo.cleos.ui.savings

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.shadow.Shadow as DropShadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.BitmapImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import com.cleo.cleos.R
import com.cleo.cleos.data.db.SavingsSummary
import com.cleo.cleos.ui.common.appContainer
import com.cleo.cleos.ui.common.systemMotionEnabled
import kotlin.math.abs
import kotlin.random.Random

internal const val CardRatio = 85.60f / 53.98f
internal const val CardCornerPercent = 6
private const val MaxCardYaw = 13f
private const val MaxCardPitch = 8f
private val CardInk = Color(0xFF282822)
private val CardSecondaryInk = Color(0xFF46443E)
private val CardShape = RoundedCornerShape(CardCornerPercent)
private val BrowserCardShadow = DropShadow(
    radius = 8.dp,
    color = Color.Black.copy(alpha = .24f),
    offset = DpOffset(0.dp, 3.dp),
)

// The same depth order is used in the shared-element overlay and the resting stack.
internal fun deckLayer(index: Int, focus: Int, count: Int): Float =
    (count - kotlin.math.abs(index - focus)).toFloat()

@Composable
internal fun SavingsCardStack(
    ordered: List<SavingsSummary>,
    focusIndex: Int,
    sharedCard: @Composable (String) -> Modifier,
    onOpen: (String) -> Unit,
) {
    val step = 49.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(Modifier.widthIn(max = 340.dp).fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().height(maxWidth / CardRatio + step * ordered.lastIndex)) {
                ordered.forEachIndexed { index, card ->
                    key(card.account.id) {
                        val front = index == focusIndex
                        WalletMetalCard(
                            card = card,
                            modifier = Modifier.zIndex(deckLayer(index, focusIndex, ordered.size))
                                .offset(y = step * index).fillMaxWidth().then(sharedCard(card.account.id)),
                            tilted = front,
                            headingOnly = !front,
                            headingAtBottom = index > focusIndex,
                            onClick = { onOpen(card.account.id) },
                            clickLabel = "查看卡片详情",
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun WalletMetalCard(
    card: SavingsSummary,
    modifier: Modifier = Modifier,
    tilted: Boolean = false,
    headingOnly: Boolean = false,
    headingAtBottom: Boolean = false,
    onClick: (() -> Unit)? = null,
    clickLabel: String? = null,
    useSoftShadow: Boolean = false,
) {
    val respondsToDrag = tilted && systemMotionEnabled()
    val covers = appContainer().images
    val context = LocalContext.current
    val artwork = card.account.coverImage
    val photo = remember(artwork, covers, context) {
        artwork?.let { ImageRequest.Builder(context).data(covers.file(it)).allowHardware(false).build() }
    }
    var lightWatermarkArea by remember(artwork) { mutableStateOf<Boolean?>(null) }
    var dragging by remember(card.account.id) { mutableStateOf(false) }
    var horizontal by remember(card.account.id) { mutableFloatStateOf(0f) }
    var vertical by remember(card.account.id) { mutableFloatStateOf(0f) }
    fun resetTilt() {
        dragging = false
        horizontal = 0f
        vertical = 0f
    }
    val angleY by animateFloatAsState(if (respondsToDrag) horizontal else 0f,
        animationSpec = if (dragging || !respondsToDrag) snap() else spring(stiffness = 440f), label = "wallet yaw")
    val angleX by animateFloatAsState(if (respondsToDrag) vertical else 0f,
        animationSpec = if (dragging || !respondsToDrag) snap() else spring(stiffness = 440f), label = "wallet pitch")
    val drag = if (!respondsToDrag) Modifier else Modifier.pointerInput(card.account.id, onClick == null) {
        fun rotate(dx: Float, dy: Float) {
            val scale = 50f / size.width.coerceAtLeast(1)
            horizontal = (horizontal + dx * scale).coerceIn(-MaxCardYaw, MaxCardYaw)
            vertical = (vertical - dy * scale).coerceIn(-MaxCardPitch, MaxCardPitch)
        }
        if (onClick == null) {
            detectDragGestures(onDragStart = { dragging = true }, onDragEnd = ::resetTilt, onDragCancel = ::resetTilt) { _, delta ->
                rotate(delta.x, delta.y)
            }
        } else {
            detectHorizontalDragGestures(onDragStart = { dragging = true }, onDragEnd = ::resetTilt, onDragCancel = ::resetTilt) { change, dx ->
                rotate(dx, change.positionChange().y)
            }
        }
    }
    val tap = if (onClick == null) Modifier else Modifier.clickable(
        role = Role.Button, onClickLabel = clickLabel, onClick = onClick,
    )
    val cardShadow = if (useSoftShadow) Modifier.dropShadow(CardShape, BrowserCardShadow)
        else Modifier.shadow(6.dp, CardShape, clip = false)
    BoxWithConstraints(
        modifier.aspectRatio(CardRatio).then(drag).graphicsLayer {
            rotationY = angleY
            rotationX = angleX
            cameraDistance = 32.dp.toPx()
        }.then(cardShadow).clip(CardShape).then(tap),
    ) {
        val hasPhoto = lightWatermarkArea != null
        Box(Modifier.matchParentSize().cardFinish(card.account.personal, hasPhoto, { angleY }, { angleX })) {
            if (photo != null) {
                AsyncImage(model = photo, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                    onSuccess = { state ->
                        lightWatermarkArea = (state.result.image as? BitmapImage)?.bitmap?.let(::lightCardSignatureArea) ?: true
                    },
                    onError = { lightWatermarkArea = null })
            }
        }
        val badge = Color.White.copy(alpha = if (hasPhoto) .75f else .28f)
        val dense = maxHeight < 148.dp
        Column(Modifier.fillMaxSize().padding(horizontal = if (dense) 13.dp else 20.dp, vertical = if (dense) 10.dp else 15.dp),
            verticalArrangement = if (headingAtBottom) Arrangement.Bottom else Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f)) {
                    val label = if (hasPhoto) Modifier.clip(RoundedCornerShape(50)).background(badge)
                        .padding(horizontal = 9.dp, vertical = 3.dp) else Modifier
                    Text(card.account.title, modifier = label, color = CardInk,
                        fontSize = if (dense) 13.sp else 16.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(if (card.account.personal) "TA 自己" else "共同", color = CardSecondaryInk,
                    fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(badge)
                        .padding(horizontal = 9.dp, vertical = 3.dp))
            }
            if (!headingOnly) {
                if (hasPhoto) {
                    val ink = if (lightWatermarkArea == true) Color(0xFF403630).copy(alpha = .35f)
                        else Color.White.copy(alpha = .53f)
                    val reflection = if (respondsToDrag) Modifier.signatureReflection({ angleY }, { angleX }) else Modifier
                    Image(painterResource(R.drawable.wallet_card_watermark), contentDescription = null,
                        modifier = Modifier.align(Alignment.End).width(if (dense) 63.dp else 84.dp)
                            .aspectRatio(736f / 192f).then(reflection),
                        colorFilter = ColorFilter.tint(ink))
                } else {
                    Text("CLEOS", color = Color(0xFF514C43), modifier = Modifier.align(Alignment.End),
                        style = TextStyle(fontSize = if (dense) 13.sp else 17.sp, letterSpacing = 2.1.sp,
                            fontWeight = FontWeight.Bold,
                            shadow = Shadow(Color.White.copy(alpha = .88f), Offset(0f, 1.3f), .7f)))
                }
            }
        }
    }
}

/** Catch light on the photo watermark while the card turns. Its resting ink follows the cover. */
private fun Modifier.signatureReflection(yaw: () -> Float, pitch: () -> Float): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
        val gold = Color(0xFFFFE3AF)
        val reflection = Brush.linearGradient(
            0f to gold.copy(alpha = 0f),
            .46f to gold.copy(alpha = .58f),
            .62f to gold.copy(alpha = .27f),
            1f to gold.copy(alpha = 0f),
            start = Offset(size.width * .27f, size.height * .10f),
            end = Offset(size.width * .69f, size.height * .70f),
        )
        onDrawWithContent {
            drawContent()
            val horizontal = yaw() / MaxCardYaw
            val vertical = -pitch() / MaxCardPitch
            val strength = ((maxOf(abs(horizontal), abs(vertical)) - .08f) / .75f).coerceIn(0f, 1f)
            if (strength == 0f) return@onDrawWithContent
            val shift = Offset(size.width * (.56f * horizontal + .19f * vertical), size.height * .22f * vertical)
            translate(shift.x, shift.y) {
                drawRect(reflection, topLeft = -shift, size = size, alpha = strength, blendMode = BlendMode.SrcAtop)
            }
        }
    }

/** Sample the photo behind the signature, in the same center crop the card uses. */
private fun lightCardSignatureArea(bitmap: Bitmap): Boolean {
    val width = minOf(bitmap.width.toFloat(), bitmap.height * CardRatio)
    val height = width / CardRatio
    val left = (bitmap.width - width) / 2f
    val top = (bitmap.height - height) / 2f
    var sum = 0f
    for (row in 0..2) for (column in 0..3) {
        val x = (left + width * (.72f + .065f * column)).toInt().coerceIn(0, bitmap.width - 1)
        val y = (top + height * (.79f + .063f * row)).toInt().coerceIn(0, bitmap.height - 1)
        val pixel = Color(bitmap.getPixel(x, y))
        sum += pixel.luminance() * pixel.alpha + .75f * (1f - pixel.alpha)
    }
    return sum / 12 >= .34f
}

private fun Modifier.cardFinish(
    personal: Boolean,
    hasPhoto: Boolean,
    yaw: () -> Float,
    pitch: () -> Float,
): Modifier = drawWithCache {
    val colors = if (personal) listOf(Color(0xFFC7B69E), Color(0xFFF3E5D2), Color(0xFFD1BEA4))
        else listOf(Color(0xFFADB8BF), Color(0xFFEBEFF1), Color(0xFFBDC6CC))
    val metal = Brush.linearGradient(
        0f to colors[0], .46f to colors[1], 1f to colors[2],
        start = Offset.Zero, end = Offset(size.width, size.height),
    )
    val lightWidth = size.width * .56f
    val lightHeight = size.height * .53f
    val reflectionStart = Offset(size.width * .10f, size.height * .17f)
    val reflectionEnd = reflectionStart + Offset(lightWidth, lightHeight)
    val reflectionCenter = (reflectionStart + reflectionEnd) / 2f
    val reflection = Brush.linearGradient(
        0f to Color.Transparent,
        .34f to Color.White.copy(alpha = if (hasPhoto) .018f else .13f),
        .5f to Color.White.copy(alpha = if (hasPhoto) .095f else .65f),
        .67f to Color.White.copy(alpha = if (hasPhoto) .018f else .16f),
        1f to Color.Transparent,
        start = reflectionStart, end = reflectionEnd,
    )
    val random = Random(67)
    val flakes = if (hasPhoto) emptyList() else List(210) {
        Offset(size.width * (.025f + .95f * random.nextFloat()), size.height * (.04f + .92f * random.nextFloat()))
    }
    val shadedEdge = Brush.verticalGradient(listOf(
        Color.Transparent, Color(0xFF262727).copy(alpha = .035f), Color(0xFF262727).copy(alpha = .26f),
    ))
    val corner = size.minDimension * (CardCornerPercent / 100f)
    val outerInset = (.95.dp.toPx()).coerceAtMost(corner)
    val rimSize = Size(size.width - 2 * outerInset, size.height - 2 * outerInset)
    val rimTopLeft = Offset(outerInset, outerInset)
    val rimRadius = CornerRadius(corner - outerInset)
    val flakeSize = .34.dp.toPx()
    val lightSpan = lightWidth * lightWidth + lightHeight * lightHeight
    onDrawWithContent {
        if (size.isEmpty()) {
            drawContent()
            return@onDrawWithContent
        }
        if (!hasPhoto) drawRect(metal)
        drawContent()
        val yawDegrees = yaw()
        val pitchDegrees = pitch()
        val shift = Offset(size.width * yawDegrees * .036f, -size.height * pitchDegrees * .052f)
        translate(shift.x, shift.y) { drawRect(reflection, topLeft = -shift, size = size) }
        flakes.forEachIndexed { index, point ->
            val relative = point - reflectionCenter - shift
            val distance = abs(relative.x * lightWidth + relative.y * lightHeight) / lightSpan
            val glint = (1f - distance * 6f).coerceIn(0f, 1f)
            drawCircle(Color.White.copy(alpha = .16f + .49f * glint),
                radius = flakeSize * (.7f + (index % 4) * .24f), center = point)
        }
        drawRoundRect(shadedEdge, topLeft = rimTopLeft, size = rimSize,
            cornerRadius = rimRadius, style = Stroke(1.2.dp.toPx()))

        val horizontalTilt = yawDegrees / MaxCardYaw
        val verticalTilt = -pitchDegrees / MaxCardPitch
        val tilt = maxOf(abs(horizontalTilt), abs(verticalTilt))
        val fade = ((tilt - .06f) / .76f).coerceIn(0f, 1f)
        if (fade > 0f) {
            val opacity = .81f * fade * fade * (3f - 2f * fade)
            // Project the tilt direction onto the rim so the brightest point follows the turning edge.
            val edgeCenter = Offset(
                (1f + horizontalTilt / tilt) * size.width / 2f,
                (1f + verticalTilt / tilt) * size.height / 2f,
            )
            val edgeLight = Brush.radialGradient(
                colors = listOf(Color.White.copy(alpha = opacity), Color.White.copy(alpha = .28f * opacity), Color.Transparent),
                center = edgeCenter, radius = size.minDimension * .69f,
            )
            drawRoundRect(edgeLight, topLeft = rimTopLeft, size = rimSize,
                cornerRadius = rimRadius, style = Stroke(.9.dp.toPx()))
        }
    }
}
