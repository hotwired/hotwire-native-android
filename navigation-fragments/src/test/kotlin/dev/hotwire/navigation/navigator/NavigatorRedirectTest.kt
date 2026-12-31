package dev.hotwire.navigation.navigator

import android.os.Bundle
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import dev.hotwire.core.config.Hotwire
import dev.hotwire.core.security.Origin
import dev.hotwire.core.security.OriginTrustPolicy
import dev.hotwire.core.turbo.config.PathConfiguration
import dev.hotwire.core.turbo.visit.VisitAction
import dev.hotwire.core.turbo.visit.VisitOptions
import dev.hotwire.core.turbo.visit.VisitProposal
import dev.hotwire.core.turbo.visit.VisitResponse
import dev.hotwire.navigation.activities.HotwireActivity
import dev.hotwire.navigation.config.HotwireNavigation
import dev.hotwire.navigation.config.registerRouteDecisionHandlers
import dev.hotwire.navigation.routing.Router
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
    fun `renders the response when redirected to the previous page`() {
        route(PAGE_LOCATION)
        val page = navigator.currentDestination
        route(FORM_LOCATION)
        redirect(PAGE_LOCATION)

        assertThat(navigator.currentDestination).isSameAs(page)
        assertThat(navigator.previousLocation).isEqualTo(START_LOCATION)
        assertThat(visit.location).isEqualTo(PAGE_LOCATION)
        assertThat(visit.options.action).isEqualTo(VisitAction.RESTORE)
        assertThat(visit.options.response).isEqualTo(RESPONSE)
    }

    @Test
    fun `renders the response when redirected to the previous modal`() {
        route(PAGE_LOCATION)
        route("$BASE_URL/modal")
        route("$BASE_URL/modal/form")
        redirect("$BASE_URL/modal")

        assertThat(navigator.previousLocation).isEqualTo(PAGE_LOCATION)
        assertThat(visit.location).isEqualTo("$BASE_URL/modal")
        assertThat(visit.options.response).isEqualTo(RESPONSE)
    }

    @Test
    fun `renders the response when redirected from a sheet to the modal under it`() {
        route(PAGE_LOCATION)
        route("$BASE_URL/modal")
        val modal = navigator.currentDestination
        route("$BASE_URL/sheet")
        redirect("$BASE_URL/modal")

        assertThat(navigator.currentDestination).isSameAs(modal)
        assertThat(navigator.previousLocation).isEqualTo(PAGE_LOCATION)
        assertThat(visit.location).isEqualTo("$BASE_URL/modal")
        assertThat(visit.options.response).isEqualTo(RESPONSE)
        assertThat(navigator.session.webView.isAttachedToWindow).isTrue()
    }

    @Test
    fun `renders the response when redirected from a sheet to the start page`() {
        route("$BASE_URL/sheet")
        redirect(START_LOCATION)

        assertThat(navigator.isAtStartDestination()).isTrue()
        assertThat(visit.location).isEqualTo(START_LOCATION)
        assertThat(visit.options.response).isEqualTo(RESPONSE)
    }

    @Test
    fun `renders the response when redirected to a new root page`() {
        route(FORM_LOCATION)
        redirect("$BASE_URL/new-root")

        assertThat(navigator.isAtStartDestination()).isTrue()
        assertThat(visit.location).isEqualTo("$BASE_URL/new-root")
        assertThat(visit.options.response).isEqualTo(RESPONSE)
    }

    @Test
    fun `renders the response when the activity was recreated before the redirect`() {
        route(PAGE_LOCATION)
        route(FORM_LOCATION)
        controller.recreate()
        idle()
        redirect(PAGE_LOCATION)

        assertThat(visit.location).isEqualTo(PAGE_LOCATION)
        assertThat(visit.options.response).isEqualTo(RESPONSE)
    }

    @Test
    fun `visits the redirect's location when only the query of the previous page is different`() {
        route("$BASE_URL/search?q=old")
        route(FORM_LOCATION)
        redirect("$BASE_URL/search?q=new")

        assertThat(navigator.previousLocation).isEqualTo(START_LOCATION)
        assertThat(visit.location).isEqualTo("$BASE_URL/search?q=new")
        assertThat(visit.options.response).isEqualTo(RESPONSE)
    }

    @Test
    fun `renders the response only once`() {
        route(PAGE_LOCATION)
        route(FORM_LOCATION)
        redirect(PAGE_LOCATION)
        route(FORM_LOCATION)
        navigator.pop()
        idle()

        assertThat(visit.location).isEqualTo(PAGE_LOCATION)
        assertThat(visit.options.response).isNull()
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

    @Test
    fun `a second redirect in the background doesn't change the page before the previous one`() {
        route(PAGE_LOCATION)
        route(FORM_LOCATION)
        val callback = requireNotNull(visit.callback)

        controller.pause().stop()
        callback.visitProposedToLocation(PAGE_LOCATION, VisitOptions(response = RESPONSE))
        callback.visitProposedToLocation(PAGE_LOCATION, VisitOptions(response = RESPONSE))
        controller.start().resume()
        idle()

        assertThat(navigator.location).isEqualTo(START_LOCATION)
        assertThat(visit.location).isEqualTo(START_LOCATION)
        assertThat(visit.options.response).isNull()
    }

    @Test
    fun `keeps the previous page's location when the redirect is to another origin`() {
        val policy = Hotwire.config.originTrustPolicy
        Hotwire.config.originTrustPolicy = object : OriginTrustPolicy() {
            override fun isTrustedForNavigation(origin: Origin) = true
            override fun isTrustedForNativeAccess(origin: Origin) = true
        }

        try {
            route(PAGE_LOCATION)
            route(FORM_LOCATION)
            redirect("https://example.org/page")

            assertThat(navigator.location).isEqualTo(PAGE_LOCATION)
            assertThat(visit.location).isEqualTo(PAGE_LOCATION)
            assertThat(visit.options.response).isNull()
        } finally {
            Hotwire.config.originTrustPolicy = policy
        }
    }

    @Test
    fun `route decision handlers see whether a visit is a redirect`() {
        val proposals = recordProposals {
            route(PAGE_LOCATION)
            requireNotNull(visit.callback).visitProposedToLocation(FORM_LOCATION, VisitOptions(isRedirect = true))
        }

        assertThat(proposals.map { it.location to it.options.isRedirect })
            .containsExactly(PAGE_LOCATION to false, FORM_LOCATION to true)
    }

    @Test
    fun `route decision handlers see a cross-origin redirect`() {
        route(PAGE_LOCATION)
        val callback = requireNotNull(visit.callback)
        val proposals = recordProposals {
            callback.visitProposedToCrossOriginRedirect("https://example.org/page")
        }

        assertThat(proposals.single().location).isEqualTo("https://example.org/page")
        assertThat(proposals.single().options).isEqualTo(VisitOptions(isRedirect = true))
    }

    @Test
    fun `a page is a redirect only for the visit that opened it`() {
        requireNotNull(visit.callback).visitProposedToLocation(PAGE_LOCATION, VisitOptions(isRedirect = true))
        idle()
        assertThat(visit.options.isRedirect).isTrue()

        route(FORM_LOCATION)
        assertThat(visit.options.isRedirect).isFalse()

        navigator.pop()
        idle()
        assertThat(visit.location).isEqualTo(PAGE_LOCATION)
        assertThat(visit.options.isRedirect).isFalse()
    }

    private fun recordProposals(block: () -> Unit): List<VisitProposal> {
        val router = HotwireNavigation.router
        val handler = RecordingRouteDecisionHandler()
        Hotwire.registerRouteDecisionHandlers(handler)

        try {
            block()
            idle()
        } finally {
            HotwireNavigation.router = router
        }
        return handler.proposals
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

    private class RecordingRouteDecisionHandler : Router.RouteDecisionHandler {
        override val name = "recording"
        val proposals = mutableListOf<VisitProposal>()

        override fun matches(proposal: VisitProposal, configuration: NavigatorConfiguration) = true

        override fun handle(
            proposal: VisitProposal,
            configuration: NavigatorConfiguration,
            activity: HotwireActivity
        ): Router.Decision {
            proposals.add(proposal)
            return Router.Decision.CANCEL
        }
    }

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
