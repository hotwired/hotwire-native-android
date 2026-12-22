package dev.hotwire.navigation.navigator

import android.os.Bundle
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import dev.hotwire.core.config.Hotwire
import dev.hotwire.core.turbo.config.PathConfiguration
import dev.hotwire.core.turbo.visit.VisitOptions
import dev.hotwire.core.turbo.visit.VisitResponse
import dev.hotwire.navigation.activities.HotwireActivity
import dev.hotwire.navigation.config.registerFragmentDestinations
import dev.hotwire.navigation.destinations.HotwireDestinationDeepLink
import dev.hotwire.navigation.fragments.HotwireFragment
import dev.hotwire.navigation.fragments.HotwireWebBottomSheetFragment
import dev.hotwire.navigation.fragments.HotwireWebFragment
import dev.hotwire.navigation.util.dispatcherProvider
import kotlinx.coroutines.Dispatchers
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class NavigatorClearAllTest {

    private lateinit var navigator: Navigator
    private val visit get() = requireNotNull(navigator.session.currentVisit)

    @Before
    fun setUp() {
        // So visits have started when the main looper is idle
        dispatcherProvider.io = Dispatchers.Main
        loadPathConfiguration("json/redirect-configuration.json")
        launch(START_LOCATION)
    }

    @After
    fun tearDown() {
        dispatcherProvider.io = Dispatchers.IO
        loadPathConfiguration("json/empty-configuration.json")
        Hotwire.registerFragmentDestinations(HotwireWebFragment::class, HotwireWebBottomSheetFragment::class)
    }

    @Test
    fun `reloads the start page from a page`() {
        route("$BASE_URL/one", "$BASE_URL/two", CLEAR_ALL_LOCATION)
        assertStartPageReloaded()
    }

    @Test
    fun `reloads the start page from a modal`() {
        route("$BASE_URL/one", "$BASE_URL/modal", CLEAR_ALL_LOCATION)
        assertStartPageReloaded()
    }

    @Test
    fun `reloads the start page from a sheet over it`() {
        route("$BASE_URL/sheet", CLEAR_ALL_LOCATION)
        assertStartPageReloaded()
    }

    @Test
    fun `reloads the start page from a sheet over another page`() {
        route("$BASE_URL/one", "$BASE_URL/sheet", CLEAR_ALL_LOCATION)
        assertStartPageReloaded()
    }

    @Test
    fun `renders the response when redirected to the start page`() {
        loadPathConfiguration("json/clear-all-start-configuration.json")
        val response = VisitResponse(statusCode = 200, responseHTML = "<html></html>")

        route("$BASE_URL/one")
        navigator.route("$START_LOCATION/", VisitOptions(response = response))
        idle()

        assertThat(navigator.isAtStartDestination()).isTrue()
        assertThat(visit.location).isEqualTo("$START_LOCATION/")
        assertThat(visit.options.response).isEqualTo(response)
    }

    @Test
    fun `refreshes a native start page when redirected to it`() {
        loadPathConfiguration("json/clear-all-start-configuration.json")
        Hotwire.registerFragmentDestinations(HotwireWebFragment::class, NativeFragment::class)
        launch(NATIVE_START_LOCATION)

        route("$BASE_URL/one")
        navigator.route(NATIVE_START_LOCATION, VisitOptions(response = VisitResponse(200, responseHTML = "<html></html>")))
        idle()

        val destination = navigator.currentDestination as NativeFragment
        assertThat(destination.refreshes).isEqualTo(1)
        assertThat(destination.fragmentViewModel.visitResponse).isNull()
    }

    @Test
    fun `clearing the back stack from the app doesn't reload the start page`() {
        route("$BASE_URL/one")
        navigator.clearAll()
        idle()

        assertThat(navigator.isAtStartDestination()).isTrue()
        assertThat(visit.location).isEqualTo(START_LOCATION)
        assertThat(visit.reload).isFalse()
    }

    private fun assertStartPageReloaded() {
        assertThat(navigator.isAtStartDestination()).isTrue()
        assertThat(visit.location).isEqualTo(START_LOCATION)
        assertThat(visit.reload).isTrue()
        assertThat(navigator.session.webView.isAttachedToWindow).isTrue()
    }

    private fun launch(startLocation: String) {
        TestActivity.startLocation = startLocation
        val activity = Robolectric.buildActivity(TestActivity::class.java).setup().get()
        navigator = requireNotNull(activity.delegate.findNavigatorHost(HOST_ID)).navigator
        idle()
    }

    private fun route(vararg locations: String) = locations.forEach {
        navigator.route(it)
        idle()
    }

    private fun loadPathConfiguration(assetFilePath: String) {
        Hotwire.loadPathConfiguration(
            context = ApplicationProvider.getApplicationContext(),
            location = PathConfiguration.Location(assetFilePath = assetFilePath)
        )
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    class TestActivity : HotwireActivity() {
        override fun navigatorConfigurations() = listOf(
            NavigatorConfiguration(name = "main", startLocation = startLocation, navigatorHostId = HOST_ID)
        )

        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(com.google.android.material.R.style.Theme_Material3_Light_NoActionBar)
            super.onCreate(savedInstanceState)
            setContentView(FrameLayout(this).apply { id = HOST_ID })
            supportFragmentManager.beginTransaction().add(HOST_ID, NavigatorHost()).commitNow()
        }

        companion object {
            var startLocation = START_LOCATION
        }
    }

    @HotwireDestinationDeepLink(uri = "hotwire://fragment/native")
    class NativeFragment : HotwireFragment() {
        var refreshes = 0

        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?) =
            FrameLayout(requireContext())

        override fun refresh(displayProgress: Boolean) {
            refreshes++
        }
    }

    companion object {
        private const val BASE_URL = "https://example.com"
        private const val START_LOCATION = BASE_URL
        private const val NATIVE_START_LOCATION = "$BASE_URL/native"
        private const val CLEAR_ALL_LOCATION = "$BASE_URL/clear-all"
        private val HOST_ID = View.generateViewId()
    }
}
