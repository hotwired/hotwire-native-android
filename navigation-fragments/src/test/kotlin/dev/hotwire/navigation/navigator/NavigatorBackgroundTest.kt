package dev.hotwire.navigation.navigator

import android.os.Bundle
import android.os.Looper
import android.view.View
import androidx.fragment.app.FragmentContainerView
import androidx.test.core.app.ApplicationProvider
import dev.hotwire.core.config.Hotwire
import dev.hotwire.core.turbo.config.PathConfiguration
import dev.hotwire.navigation.R
import dev.hotwire.navigation.activities.HotwireActivity
import dev.hotwire.navigation.fragments.HotwireWebFragment
import dev.hotwire.navigation.views.HotwireSwipeRefreshLayout
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController

// The Navigation library ignores every change to the back stack while the app is in the background.
@RunWith(RobolectricTestRunner::class)
class NavigatorBackgroundTest {

    private lateinit var controller: ActivityController<HostActivity>
    private lateinit var host: NavigatorHost
    private val navigator get() = host.navigator

    @Before
    fun setUp() {
        loadPathConfiguration("json/modal-configuration.json")
        controller = Robolectric.buildActivity(HostActivity::class.java).setup()
        host = controller.get().supportFragmentManager.findFragmentById(HOST_ID) as NavigatorHost
        idle()
    }

    @After
    fun tearDown() {
        loadPathConfiguration("json/empty-configuration.json")
    }

    @Test
    fun `clearing in the background waits for the app to return`() {
        route(PAGE_LOCATION)
        var cleared = 0

        enterBackground()
        navigator.clearAll { cleared++ }
        idle()
        assertThat(cleared).isZero()

        returnToForeground()
        assertThat(cleared).isEqualTo(1)
        assertCurrentLocation(START_LOCATION, previous = null)
    }

    @Test
    fun `resetting in the background waits for the app to return`() {
        route(PAGE_LOCATION)
        var resets = 0

        enterBackground()
        navigator.reset { resets++ }
        idle()
        assertThat(resets).isZero()

        returnToForeground()
        assertThat(resets).isEqualTo(1)
        assertCurrentLocation(START_LOCATION, previous = null)
    }

    @Test
    fun `resetting in the background under a bottom sheet shows the start destination`() {
        loadPathConfiguration("json/render-process-gone-configuration.json")
        route(PAGE_LOCATION)
        route(SHEET_LOCATION)

        enterBackground()
        navigator.reset()
        idle()
        returnToForeground()

        assertCurrentLocation(START_LOCATION, previous = null)
    }

    // Such as a form submission whose response arrives after the user leaves the app.
    @Test
    fun `routing out of a modal in the background waits for the app to return`() {
        route(MODAL_LOCATION)

        enterBackground()
        route(PAGE_LOCATION)
        assertThat(navigator.location).isEqualTo(MODAL_LOCATION)

        returnToForeground()
        assertCurrentLocation(PAGE_LOCATION, previous = START_LOCATION)
    }

    // Android delivers a notification's Intent after the activity starts, but before it resumes.
    @Test
    fun `a notification tapped while navigation is held is shown last`() {
        enterBackground()
        route(PAGE_LOCATION)

        controller.start()
        route(OTHER_LOCATION)
        controller.resume()
        idle()

        assertCurrentLocation(OTHER_LOCATION, previous = PAGE_LOCATION)
    }

    @Test
    fun `navigation that starts right before the app enters the background isn't lost`() {
        navigator.route(PAGE_LOCATION)

        enterBackground()
        idle()
        returnToForeground()

        assertCurrentLocation(PAGE_LOCATION, previous = START_LOCATION)
    }

    @Test
    fun `navigation is dropped when its host is destroyed first`() {
        route(PAGE_LOCATION)
        var resets = 0

        navigator.reset { resets++ }
        controller.pause().stop().destroy()
        idle()

        assertThat(resets).isZero()
    }

    @Test
    fun `navigation is dropped when its host is already destroyed`() {
        var resets = 0
        controller.pause().stop().destroy()

        navigator.reset { resets++ }
        idle()

        assertThat(resets).isZero()
    }

    @Test
    fun `popping and routing back to back does both`() {
        route(OTHER_LOCATION)

        navigator.pop()
        navigator.route(PAGE_LOCATION)
        idle()

        assertCurrentLocation(PAGE_LOCATION, previous = START_LOCATION)
    }

    @Test
    fun `clearing twice keeps the start destination`() {
        route(PAGE_LOCATION)

        navigator.clearAll()
        navigator.clearAll()
        idle()

        assertCurrentLocation(START_LOCATION, previous = null)
    }

    private fun assertCurrentLocation(location: String, previous: String?) {
        assertThat(navigator.location).isEqualTo(location)
        assertThat(navigator.previousLocation).isEqualTo(previous)

        val destination = navigator.currentDestination as HotwireWebFragment
        val refreshLayout = destination.requireView().findViewById<HotwireSwipeRefreshLayout>(R.id.hotwire_webView_container)
        assertThat(destination.location).isEqualTo(location)
        assertThat(navigator.session.webView.parent).isSameAs(refreshLayout.webViewContainer)
    }

    private fun route(location: String) {
        navigator.route(location)
        idle()
    }

    private fun enterBackground() {
        controller.pause().stop()
    }

    private fun returnToForeground() {
        controller.start().resume()
        idle()
    }

    private fun loadPathConfiguration(assetFilePath: String) {
        Hotwire.loadPathConfiguration(
            context = ApplicationProvider.getApplicationContext(),
            location = PathConfiguration.Location(assetFilePath = assetFilePath)
        )
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    class HostActivity : HotwireActivity() {
        override fun navigatorConfigurations() = listOf(NavigatorConfiguration("test", START_LOCATION, HOST_ID))

        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(com.google.android.material.R.style.Theme_Material3_Light_NoActionBar)
            super.onCreate(savedInstanceState)
            setContentView(FragmentContainerView(this).apply { id = HOST_ID })
            supportFragmentManager.beginTransaction().add(HOST_ID, NavigatorHost()).commitNow()
        }
    }

    companion object {
        private const val START_LOCATION = "https://example.com/start"
        private const val PAGE_LOCATION = "https://example.com/page"
        private const val OTHER_LOCATION = "https://example.com/other"
        private const val MODAL_LOCATION = "https://example.com/modal"
        private const val SHEET_LOCATION = "https://example.com/web-sheet"
        private val HOST_ID = View.generateViewId()
    }
}
