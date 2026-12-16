package cloud.nalet.chino.mobile.data

import cloud.nalet.chino.mobile.data.api.FakeServer
import cloud.nalet.chino.mobile.data.api.respondJson
import cloud.nalet.chino.mobile.data.api.respondText
import cloud.nalet.chino.mobile.ui.home.HomeRow
import cloud.nalet.chino.mobile.ui.settings.HomeRowsSwitch
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The rows of home an account switched off (change 16.C28): kept by the
 * account as `home_rows_hidden` beside Separate movies and shows, read and
 * saved through /api/v1/me/settings with the account's own bearer, a copy of
 * the last answer on the phone, forgotten when the account leaves it.
 */
class HomeRowsHiddenSettingTest {
    private val active = MutableStateFlow<String?>("anna")
    private val device = MemoryKnownChoices()

    /** chino-api's settings route: GET answers [hidden], PATCH applies the
     *  body's `add` and `remove` to the list it holds and answers it. */
    private class Route(var hidden: List<String> = emptyList(), var patchStatus: HttpStatusCode = HttpStatusCode.OK) {
        val bodies = mutableListOf<String>()
        fun json() = """{"watchlist_by_kind":false,"home_rows_hidden":[${hidden.joinToString(",") { "\"$it\"" }}]}"""
    }

    private fun ids(of: String, key: String): List<String> =
        Regex("\"$key\":\\[([^\\]]*)]").find(of)!!.groupValues[1].split(",").map { it.trim().trim('"') }.filter { it.isNotEmpty() }

    private fun TestScope.serverOf(route: Route) =
        FakeServer(accessToken = { "tok-shared" }, dispatcher = StandardTestDispatcher(testScheduler)) { request ->
            if (request.url.encodedPath != "/api/v1/me/settings") return@FakeServer respondText("not found", HttpStatusCode.NotFound)
            when (request.method) {
                HttpMethod.Get -> respondJson(route.json())
                HttpMethod.Patch -> if (route.patchStatus != HttpStatusCode.OK) {
                    respondText("no", route.patchStatus)
                } else {
                    val body = (request.body as TextContent).text
                    route.bodies += body
                    route.hidden = (route.hidden + ids(body, "add")).distinct() - ids(body, "remove").toSet()
                    respondJson(route.json())
                }
                else -> respondText("method not allowed", HttpStatusCode.MethodNotAllowed)
            }
        }

    private fun TestScope.settings(server: FakeServer) =
        AccountSettings(server.api, active, { active.value }, { id -> "tok-$id".takeIf { active.value == id } }, backgroundScope, device)

    @Test
    fun change16_C28_theRowsSwitchedOffAreReadWithTheAccountsBearerAndKeptOnThePhone() = runTest {
        val route = Route(hidden = listOf("next-up", "top-rated"))
        val server = serverOf(route)
        val settings = settings(server)

        assertEquals(listOf("next-up", "top-rated"), settings.read()?.homeRowsHidden)
        assertEquals("Bearer tok-anna", server.requests.single().headers[HttpHeaders.Authorization])
        runCurrent()
        assertEquals(listOf("next-up", "top-rated"), settings.setting.value?.homeRowsHidden)
        assertEquals(listOf("next-up", "top-rated"), device.homeRowsHidden("anna"))
    }

    @Test
    fun change16_C28_noRowIsSwitchedOffUntilTheAccountSaysSo() = runTest {
        val settings = settings(serverOf(Route()))

        assertEquals(emptyList(), settings.setting.value?.homeRowsHidden)
        assertEquals(emptyList(), settings.read()?.homeRowsHidden)
    }

    @Test
    fun change16_C28_aSwitchSendsOnlyTheRowItChangedInAddOrRemove() = runTest {
        val route = Route(hidden = listOf("top-rated"))
        val server = serverOf(route)
        val settings = settings(server)
        val switch = HomeRowsSwitch(settings, backgroundScope)
        settings.read()
        runCurrent()

        switch.press(HomeRow.NextUp, on = false)
        runCurrent()
        val first = server.requests.single { it.method == HttpMethod.Patch }
        assertEquals("""{"home_rows_hidden":{"add":["next-up"],"remove":[]}}""", (first.body as TextContent).text)
        assertEquals("Bearer tok-anna", first.headers[HttpHeaders.Authorization])

        switch.press(HomeRow.TopRated, on = true)
        runCurrent()
        assertEquals("""{"home_rows_hidden":{"add":[],"remove":["top-rated"]}}""", route.bodies.last())
        // The server's answer is the saved choice.
        assertEquals(listOf("next-up"), switch.state.value?.hidden)
        assertEquals(listOf("next-up"), settings.setting.value?.homeRowsHidden)
    }

    @Test
    fun change16_C28_aChangeShowsAtOnceAndAQuickSecondOneWaitsForTheFirst() = runTest {
        val route = Route()
        val server = serverOf(route)
        val settings = settings(server)
        val switch = HomeRowsSwitch(settings, backgroundScope)
        settings.read()
        runCurrent()

        // Two presses before either is answered: both show at once.
        switch.press(HomeRow.NextUp, on = false)
        switch.press(HomeRow.TopRated, on = false)
        assertEquals(listOf("next-up", "top-rated"), settings.current()?.homeRowsHidden)
        runCurrent()
        // Sent one after the other, in the order of the changes.
        assertEquals(
            listOf(
                """{"home_rows_hidden":{"add":["next-up"],"remove":[]}}""",
                """{"home_rows_hidden":{"add":["top-rated"],"remove":[]}}""",
            ),
            route.bodies,
        )
        assertEquals(listOf("next-up", "top-rated"), settings.setting.value?.homeRowsHidden)
    }

    @Test
    fun change16_C28_aSaveRefusedPutsTheSwitchesAndHomeBackToTheLastSavedChoice() = runTest {
        val route = Route(hidden = listOf("top-rated"), patchStatus = HttpStatusCode.ServiceUnavailable)
        val server = serverOf(route)
        val settings = settings(server)
        val switch = HomeRowsSwitch(settings, backgroundScope)
        settings.read()
        runCurrent()

        switch.press(HomeRow.NextUp, on = false)
        // Shown at once ...
        assertEquals(listOf("top-rated", "next-up"), settings.current()?.homeRowsHidden)
        runCurrent()
        // ... and back to what was saved, with the failure said.
        assertEquals(listOf("top-rated"), switch.state.value?.hidden)
        assertEquals(listOf("top-rated"), settings.setting.value?.homeRowsHidden)
        assertEquals(true, switch.state.value?.failure != null)
    }

    @Test
    fun change16_C28_aRefusedSaveTakesTheChangesWaitingBehindItWithIt() = runTest {
        val route = Route(patchStatus = HttpStatusCode.ServiceUnavailable)
        val server = serverOf(route)
        val settings = settings(server)
        val switch = HomeRowsSwitch(settings, backgroundScope)
        settings.read()
        runCurrent()

        switch.press(HomeRow.NextUp, on = false)
        switch.press(HomeRow.TopRated, on = false)
        runCurrent()
        assertEquals(emptyList(), settings.setting.value?.homeRowsHidden)
        assertEquals(1, server.requests.count { it.method == HttpMethod.Patch })
    }

    @Test
    fun change16_C28_anAccountThatLeavesThePhoneTakesItsCopyWithIt() = runTest {
        val server = serverOf(Route(hidden = listOf("top-rated")))
        val settings = settings(server)
        settings.read()
        runCurrent()

        settings.forget("anna")
        assertEquals(null, device.homeRowsHidden("anna"))
    }
}
