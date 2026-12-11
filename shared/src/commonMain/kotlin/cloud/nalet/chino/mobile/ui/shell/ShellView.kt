package cloud.nalet.chino.mobile.ui.shell

import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * What the shell shows: the tab that is open and the words in the search
 * field. While the field has words, the results take the page's place and no
 * tab is the current one (change 9.C11 of the specification, its section
 * 9.4.1).
 */
internal data class ShellView(val section: Section, val query: String) {
    /** The results take the page's place while the field has words. */
    val showsResults: Boolean get() = query.isNotBlank()

    /** The tab marked as the current one: none while the results show. */
    val currentTab: Section? get() = if (showsResults) null else section
}

/** What a person does in the shell's bars. */
internal sealed interface ShellInput {
    /** A tap on a tab, the open one too. */
    data class Tab(val section: Section) : ShellInput

    /** A tap on × at the field's end. */
    data object Clear : ShellInput

    /** The field's words after a key. */
    data class Typed(val words: String) : ShellInput
}

/** What an input does to the phone's keyboard, and to the field's focus. */
internal enum class Keyboard { AsItIs, Closes, Opens }

/** The shell after an input, and what the keyboard does with it. */
internal data class ShellStep(val view: ShellView, val keyboard: Keyboard)

/**
 * What an input makes of the shell (change 9.C11): a tab closes the search -
 * it empties the field, closes the keyboard and opens its view; × empties
 * the field and keeps it open, with the keyboard, on the tab as it was;
 * typing changes the words alone.
 */
internal fun shellStep(view: ShellView, input: ShellInput): ShellStep = when (input) {
    is ShellInput.Tab -> ShellStep(ShellView(input.section, query = ""), Keyboard.Closes)
    ShellInput.Clear -> ShellStep(view.copy(query = ""), Keyboard.Opens)
    is ShellInput.Typed -> ShellStep(view.copy(query = input.words), Keyboard.AsItIs)
}

/**
 * A tab asked for on a screen over the shell that keeps the frame - an
 * addon's page (19.5.3): the screen goes back to the shell, and the shell
 * opens the tab, as a tab pressed on it does.
 */
class ShellTabs {
    val asked = MutableStateFlow<Section?>(null)
}

/** The app's one [ShellTabs]. */
val LocalShellTabs = staticCompositionLocalOf { ShellTabs() }
