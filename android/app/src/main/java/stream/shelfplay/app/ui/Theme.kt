package stream.shelfplay.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage

object Palette {
    val background = Color(0xFF0C0A09)
    val surface = Color(0xFF1C1917)
    val surfaceRaised = Color(0xFF292524)
    val amber = Color(0xFFF59E0B)
    val amberDeep = Color(0xFFD97706)
    val textSecondary = Color(0xFFA8A29E)
    val amberGradient = Brush.verticalGradient(listOf(amber, amberDeep))
}

@Composable
fun ShelfPlayTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.amber,
            onPrimary = Color.Black,
            secondary = Palette.amberDeep,
            background = Palette.background,
            onBackground = Color.White,
            surface = Palette.background,
            onSurface = Color.White,
            surfaceVariant = Palette.surface,
            onSurfaceVariant = Palette.textSecondary,
            surfaceContainer = Palette.surface,
            surfaceContainerHigh = Palette.surfaceRaised,
            surfaceContainerHighest = Palette.surfaceRaised,
            outline = Palette.surfaceRaised,
        ),
        content = content,
    )
}

@Composable
fun Wordmark(size: TextUnit = 22.sp) {
    Text(
        "ShelfPlay",
        style = TextStyle(
            brush = Palette.amberGradient, fontSize = size, fontWeight = FontWeight.Bold,
            fontStyle = FontStyle.Italic, fontFamily = FontFamily.Serif,
        ),
    )
}

@Composable
fun CoverArt(url: String?, modifier: Modifier = Modifier, cornerRadius: Dp = 10.dp) {
    val placeholder = @Composable {
        Box(Modifier.fillMaxSize().background(Palette.surfaceRaised), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Album, null, tint = Palette.textSecondary)
        }
    }
    SubcomposeAsyncImage(
        model = url,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        loading = { placeholder() },
        error = { placeholder() },
        modifier = modifier.aspectRatio(1f).clip(RoundedCornerShape(cornerRadius)),
    )
}
