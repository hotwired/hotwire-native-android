package dev.hotwire.navigation.navigator

import android.os.Bundle
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import dev.hotwire.core.config.Hotwire
import dev.hotwire.core.turbo.config.PathConfiguration
import dev.hotwire.navigation.activities.HotwireActivity
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController

@RunWith(RobolectricTestRunner::class)
class NavigatorCurrentLocationTest {

    private lateinit var controller: ActivityController<TestActivity>
    private val navigator get() = requireNotNull(controller.get().delegate.findNavigatorHost(HOST_ID)).navigator
    private val callback get() = requireNotNull(navigator.session.currentVisit?.callback)
    private val visitLocation get() = navigator.session.currentVisit?.location

    @Before
    fun setUp() {
        loadPathConfiguration("json/render-process-gone-configuration.json")
        controller = Robolectric.buildActivity(TestActivity::class.java).setup()
        idle()
        navigator.route(PAGE_LOCATION)
        idle()
    }

    @After
    fun tearDown() {
        loadPathConfiguration("json/empty-configuration.json")
    }

    @Test
    fun `refreshes the url the page changed to`() {
        changeUrl(CHANGED_LOCATION)
        refresh()

        assertThat(visitLocation).isEqualTo(CHANGED_LOCATION)
    }

    @Test
    fun `goes back to the url the page changed to`() {
        changeUrl(CHANGED_LOCATION)
        navigator.route("$BASE_URL/other")
        idle()
        assertThat(visitLocation).isEqualTo("$BASE_URL/other")

        navigator.pop()
        idle()

        assertThat(visitLocation).isEqualTo(CHANGED_LOCATION)
    }

    @Test
    fun `closing a sheet goes back to the url the page changed to`() {
        changeUrl(CHANGED_LOCATION)
        navigator.route("$BASE_URL/web-sheet")
        idle()
        navigator.pop()
        idle()

        assertThat(visitLocation).isEqualTo(CHANGED_LOCATION)
    }

    @Test
    fun `keeps the url the page changed to when the activity is recreated`() {
        changeUrl(CHANGED_LOCATION)
        controller.recreate()
        idle()

        assertThat(visitLocation).isEqualTo(CHANGED_LOCATION)
    }

    @Test
    fun `ignores a url from another origin`() {
        changeUrl("https://example.org/page")
        refresh()

        assertThat(visitLocation).isEqualTo(PAGE_LOCATION)
    }

    @Test
    fun `the page's own url change doesn't change how the destination is presented`() {
        changeUrl("$BASE_URL/web-sheet")
        val destination = requireNotNull(navigator.currentDestination)

        assertThat(destination.location).isEqualTo(PAGE_LOCATION)
        assertThat(destination.isModal).isFalse()

        navigator.route("$BASE_URL/other")
        idle()
        navigator.route(PAGE_LOCATION)
        idle()

        // The page is the previous location, so it's popped to instead of opened again
        assertThat(navigator.location).isEqualTo(PAGE_LOCATION)
        assertThat(navigator.previousLocation).isEqualTo(START_LOCATION)
    }

    @Test
    fun `opening the page's original url again loads that url`() {
        changeUrl(CHANGED_LOCATION)
        navigator.route("$BASE_URL/other")
        idle()
        navigator.route(PAGE_LOCATION)
        idle()

        assertThat(navigator.previousLocation).isEqualTo(START_LOCATION)
        assertThat(visitLocation).isEqualTo(PAGE_LOCATION)
    }

    @Test
    fun `ignores the previous page's url until the new page renders`() {
        navigator.route("$BASE_URL/other")
        idle()
        changeUrl(CHANGED_LOCATION, rendered = false)
        refresh()

        assertThat(visitLocation).isEqualTo("$BASE_URL/other")
    }

    @Test
    fun `ignores the url of a page that loads without a visit`() {
        val webView = navigator.session.webView
        shadowOf(webView).pushEntryToHistory(PAGE_LOCATION)
        callback.visitRendered()

        webView.webViewClient.onPageStarted(webView, "$BASE_URL/submitted", null)
        changeUrl("$BASE_URL/submitted", rendered = false)
        refresh()

        assertThat(visitLocation).isEqualTo(PAGE_LOCATION)
    }

    @Test
    fun `keeps a url the page changed to while it was loading`() {
        shadowOf(navigator.session.webView).pushEntryToHistory(CHANGED_LOCATION)
        callback.visitRendered()
        refresh()

        assertThat(visitLocation).isEqualTo(CHANGED_LOCATION)
    }

    @Test
    fun `a new page doesn't use the changed url in arguments copied from another page`() {
        changeUrl(CHANGED_LOCATION)
        val arguments = requireNotNull(navigator.currentDestination).fragment.requireArguments()
        navigator.route("$BASE_URL/other", bundle = Bundle(arguments))
        idle()

        assertThat(visitLocation).isEqualTo("$BASE_URL/other")
    }

    private fun changeUrl(location: String, rendered: Boolean = true) {
        val webView = navigator.session.webView

        if (rendered) {
            shadowOf(webView).pushEntryToHistory(visitLocation)
            callback.visitRendered()
        }

        webView.webViewClient.doUpdateVisitedHistory(webView, location, false)
    }

    private fun refresh() {
        requireNotNull(navigator.currentDestination).refresh()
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
        private const val CHANGED_LOCATION = "$BASE_URL/page?tab=second"
        private val HOST_ID = View.generateViewId()
    }
}
