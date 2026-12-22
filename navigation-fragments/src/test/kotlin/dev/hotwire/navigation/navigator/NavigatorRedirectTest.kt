package dev.hotwire.navigation.navigator

import android.os.Bundle
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import dev.hotwire.core.config.Hotwire
import dev.hotwire.core.turbo.config.PathConfiguration
import dev.hotwire.core.turbo.visit.VisitOptions
import dev.hotwire.core.turbo.visit.VisitResponse
import dev.hotwire.navigation.activities.HotwireActivity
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
import org.robolectric.android.controller.ActivityController

// Turbo proposes the visit after a form submission with the response of the
// redirect, so the page doesn't need to be requested again.
@RunWith(RobolectricTestRunner::class)
class NavigatorRedirectTest {

    private lateinit var controller: ActivityController<TestActivity>
    private val navigator get() = requireNotNull(controller.get().delegate.findNavigatorHost(HOST_ID)).navigator
    private val visit get() = requireNotNull(navigator.session.currentVisit)

    @Before
    fun setUp() {
        // So visits have started when the main looper is idle
        dispatcherProvider.io = Dispatchers.Main
        loadPathConfiguration("json/redirect-configuration.json")
        controller = Robolectric.buildActivity(TestActivity::class.java).setup()
        idle()
    }

    @After
    fun tearDown() {
        dispatcherProvider.io = Dispatchers.IO
        loadPathConfiguration("json/empty-configuration.json")
    }

    @Test
    fun `refreshes the page once when redirected from a sheet to refresh`() {
        route(PAGE_LOCATION)
        route("$BASE_URL/sheet")
        redirect("$BASE_URL/refresh_historical_location")

        assertThat(navigator.location).isEqualTo(PAGE_LOCATION)
        assertThat(visit.location).isEqualTo(PAGE_LOCATION)
        assertThat(visit.reload).isTrue()
        assertThat(visit.options.response).isNull()
    }

    @Test
    fun `refreshes the page once when redirected from a modal to refresh`() {
        route(PAGE_LOCATION)
        route("$BASE_URL/modal")
        redirect("$BASE_URL/refresh_historical_location")

        assertThat(navigator.location).isEqualTo(PAGE_LOCATION)
        assertThat(visit.location).isEqualTo(PAGE_LOCATION)
        assertThat(visit.reload).isTrue()
    }

    @Test
    fun `restores the page after it was refreshed`() {
        route(PAGE_LOCATION)
        route("$BASE_URL/sheet")
        redirect("$BASE_URL/refresh_historical_location")
        route("$BASE_URL/sheet")
        navigator.pop()
        idle()

        assertThat(visit.location).isEqualTo(PAGE_LOCATION)
        assertThat(visit.reload).isFalse()
    }

    private fun route(location: String) {
        navigator.route(location)
        idle()
    }

    private fun redirect(location: String) {
        requireNotNull(visit.callback).visitProposedToLocation(location, VisitOptions(response = RESPONSE))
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
            NavigatorConfiguration(name = "main", startLocation = START_LOCATION, navigatorHostId = HOST_ID)
        )

        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(com.google.android.material.R.style.Theme_Material3_Light_NoActionBar)
            super.onCreate(savedInstanceState)
            setContentView(FrameLayout(this).apply { id = HOST_ID })

            if (savedInstanceState == null) {
                supportFragmentManager.beginTransaction().add(HOST_ID, NavigatorHost()).commitNow()
            }
        }
    }

    companion object {
        private const val BASE_URL = "https://example.com"
        private const val START_LOCATION = "$BASE_URL/start"
        private const val PAGE_LOCATION = "$BASE_URL/page"
        private const val FORM_LOCATION = "$BASE_URL/form"
        private val RESPONSE = VisitResponse(statusCode = 200, responseHTML = "<html></html>")
        private val HOST_ID = View.generateViewId()
    }
}
