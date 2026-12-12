package cloud.nalet.chino.mobile.ui.components

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import cloud.nalet.chino.mobile.ui.AccessibilityNodes
import cloud.nalet.chino.mobile.ui.screenReaderOn
import cloud.nalet.chino.mobile.ui.theme.ChinoMono
import cloud.nalet.chino.mobile.ui.theme.ChinoTheme
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An account's avatar as drawn (the specification, chino, section 3.5.4): a
 * square on the account's colour with its initials in the mono face (change
 * 3.C12), and no picture, so nobody is asked for one (change 3.C13).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AvatarDrawnTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    /** What a picture was asked for, anywhere in the app. */
    private val asked = CopyOnWriteArrayList<Any>()

    @OptIn(DelicateCoilApi::class)
    @Before
    fun noPictures() {
        SingletonImageLoader.setUnsafe(
            ImageLoader.Builder(RuntimeEnvironment.getApplication() as Application)
                .components {
                    add(Interceptor { chain ->
                        asked += chain.request.data
                        ErrorResult(null, chain.request, IOException("no pictures in this test"))
                    })
                }
                .build(),
        )
    }

    @OptIn(DelicateCoilApi::class)
    @After
    fun itsOwnLoaderAgain() = SingletonImageLoader.reset()

    private var fontScale by mutableFloatStateOf(1f)
    private var mono: FontFamily? = null

    private fun show(content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                ChinoTheme {
                    mono = ChinoMono.fontFamily
                    content()
                }
            }
        }
        compose.waitForIdle()
    }

    /** The window as drawn. */
    private fun window(): Bitmap {
        val view = compose.activity.window.decorView
        val shot = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnIdle { view.draw(Canvas(shot)) }
        return shot
    }

    // Where they are: the top bar, the account page, who's watching.
    private val sizes = listOf(36.dp, 64.dp, 88.dp)

    @Test
    fun change3_C12_aSquareAtEverySizeItsCornersInTheAccountsColour() {
        show { Row { sizes.forEach { Avatar("Alex Urban", "alex.urban@example.com", it) } } }
        val drawn = window()
        val avatars = compose.onAllNodes(hasContentDescription("Avatar for Alex Urban")).assertCountEquals(3).fetchSemanticsNodes()
        avatars.zip(sizes).forEach { (node, size) ->
            val px = node.boundsInWindow
            assertEquals(size.value * 2, px.width, "as wide as asked")
            assertEquals(size.value * 2, px.height, "as high as asked")
            for (x in listOf(px.left.toInt(), px.right.toInt() - 1)) {
                for (y in listOf(px.top.toInt(), px.bottom.toInt() - 1)) {
                    assertEquals(Color(0xFF9E86FF).toArgb(), drawn.getPixel(x, y), "$size in its corner $x, $y")
                }
            }
        }
    }

    @Test
    fun change3_C12_theInitialsAreInTheMonoFaceAndFollowTheSquareAtEveryFontSize() {
        // An accent above and a descender below: the letters' whole height.
        show { Row { sizes.forEach { Avatar("\u00C9lodie Gray", "", it) } } }
        val letters = compose.onAllNodes(hasText("\u00E9g"), useUnmergedTree = true).assertCountEquals(3).fetchSemanticsNodes()
        letters.zip(sizes).forEach { (node, size) ->
            val results = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action!!(results)
            val layout = results.single()
            assertEquals(mono, layout.layoutInput.style.fontFamily)
            val em = with(layout.layoutInput) { with(density) { style.fontSize.toPx() } }
            assertEquals(size.value * 2 * 0.42f, em, 0.5f, "the letters in $size")
            assertTrue(!layout.didOverflowHeight, "the letters' whole height in $size")
            assertTrue(layout.getLineRight(0) - layout.getLineLeft(0) <= layout.size.width, "both letters in $size")
        }

        val drawn = window()
        fontScale = 2f
        compose.waitForIdle()
        assertTrue(drawn.sameAs(window()), "a larger font size leaves the initials in their square")
    }

    @Test
    fun change3_C12_thePhonesLanguageChangesNothing() {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("tr"))
        try {
            assertEquals("ii", avatarInitials("Iris Ivy"))
            assertEquals("iris@example.com", avatarSeed("", "IRIS@EXAMPLE.COM"))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun change3_C12_aScreenReaderHearsWhoseAvatarItIsNotItsLetters() {
        screenReaderOn(compose.activity)
        var presses = 0
        show { Avatar("Alex Urban", "alex.urban@example.com", onClick = { presses++ }) }
        val avatar = compose.onNode(hasContentDescription("Avatar for Alex Urban") and hasClickAction())
        val said = checkNotNull(AccessibilityNodes(compose.activity).of(avatar.fetchSemanticsNode()))
        assertEquals("Avatar for Alex Urban", said.contentDescription)
        assertEquals(null, said.text)
        assertEquals(0, said.childCount, "nothing of its own under it")
        compose.onAllNodes(hasText("au")).assertCountEquals(0)
        avatar.performClick()
        assertEquals(1, presses)
    }

    @Test
    fun change3_C13_noPictureIsAskedForWithAnEmailAddressOrWithout() {
        show {
            Row {
                Avatar("Alex Urban", "alex.urban@example.com")
                Avatar("Anna", "")
            }
        }
        window()
        assertEquals(emptyList<Any>(), asked)
    }
}
