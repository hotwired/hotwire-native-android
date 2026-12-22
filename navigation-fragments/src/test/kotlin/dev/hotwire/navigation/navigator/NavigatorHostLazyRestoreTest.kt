package dev.hotwire.navigation.navigator

import android.os.Bundle
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentContainerView
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.bottomnavigation.BottomNavigationView
import dev.hotwire.core.config.Hotwire
import dev.hotwire.core.turbo.config.PathConfiguration
import dev.hotwire.navigation.R
import dev.hotwire.navigation.activities.HotwireActivity
import dev.hotwire.navigation.fragments.HotwireWebFragment
import dev.hotwire.navigation.tabs.HotwireBottomNavigationController
import dev.hotwire.navigation.tabs.HotwireBottomTab
import dev.hotwire.navigation.tabs.navigatorConfigurations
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

// Android restores the pages of every tab, but the first tab is selected again after each restore.
@RunWith(RobolectricTestRunner::class)
class NavigatorHostLazyRestoreTest {

    private lateinit var controller: ActivityController<TabsActivity>
    private val activity get() = controller.get()
    private val hiddenTab get() = activity.host(HIDDEN_TAB_ID)

    @Before
    fun setUp() {
        loadPathConfiguration("json/modal-configuration.json")
        controller = Robolectric.buildActivity(TabsActivity::class.java).setup()
        idle()
    }

    @After
    fun tearDown() {
        loadPathConfiguration("json/empty-configuration.json")
    }

    @Test
    fun `a lazy tab that was never selected stays unloaded after a restore`() {
        restore()

        assertThat(hiddenTab.isGraphInitialized).isFalse()
        assertThat(hiddenTab.childFragmentManager.fragments).isEmpty()
    }

    @Test
    fun `a page in a restored hidden tab can navigate`() {
        select(HIDDEN_TAB)
        restore()

        hiddenTab.navigator.route(PAGE_LOCATION)
        idle()

        assertThat(hiddenTab.navigator.location).isEqualTo(PAGE_LOCATION)
        assertThat(hiddenTab.navigator.previousLocation).isEqualTo(HIDDEN_START_LOCATION)
    }

    @Test
    fun `a hidden tab keeps its back stack and its WebView when it's restored more than once`() {
        select(HIDDEN_TAB)
        hiddenTab.navigator.route(PAGE_LOCATION)
        idle()

        restore()
        restore()
        select(HIDDEN_TAB)

        assertThat(hiddenTab.navigator.location).isEqualTo(PAGE_LOCATION)
        assertThat(hiddenTab.navigator.previousLocation).isEqualTo(HIDDEN_START_LOCATION)
        val page = hiddenTab.navigator.currentDestination as HotwireWebFragment
        val refreshLayout = page.requireView().findViewById<HotwireSwipeRefreshLayout>(R.id.hotwire_webView_container)
        assertThat(hiddenTab.navigator.session.webView.parent).isSameAs(refreshLayout.webViewContainer)
    }

    @Test
    fun `the bottom navigation is hidden after selecting a restored tab that shows a modal`() {
        select(HIDDEN_TAB)
        hiddenTab.navigator.route(MODAL_LOCATION)
        idle()

        restore()
        assertThat(activity.bottomNavigationView.isVisible).isTrue()

        select(HIDDEN_TAB)
        assertThat(activity.bottomNavigationView.isVisible).isFalse()

        select(SELECTED_TAB)
        assertThat(activity.bottomNavigationView.isVisible).isTrue()
    }

    private fun loadPathConfiguration(assetFilePath: String) {
        Hotwire.loadPathConfiguration(
            context = ApplicationProvider.getApplicationContext(),
            location = PathConfiguration.Location(assetFilePath = assetFilePath)
        )
    }

    private fun select(tabIndex: Int) {
        activity.bottomNavigationController.selectTab(tabIndex)
        idle()
    }

    private fun restore() {
        controller.recreate()
        idle()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    class TabsActivity : HotwireActivity() {
        lateinit var bottomNavigationView: BottomNavigationView
        lateinit var bottomNavigationController: HotwireBottomNavigationController

        fun host(id: Int) = supportFragmentManager.findFragmentById(id) as NavigatorHost

        override fun navigatorConfigurations() = tabs.navigatorConfigurations

        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(com.google.android.material.R.style.Theme_Material3_Light_NoActionBar)
            super.onCreate(savedInstanceState)

            bottomNavigationView = BottomNavigationView(this)
            setContentView(LinearLayout(this).apply {
                tabs.forEach { tab ->
                    addView(FragmentContainerView(context).apply { id = tab.configuration.navigatorHostId })
                }
                addView(bottomNavigationView)
            })

            if (savedInstanceState == null) {
                // The host views aren't created until the Activity starts, after the tabs are loaded.
                supportFragmentManager.beginTransaction().apply {
                    tabs.forEach { add(it.configuration.navigatorHostId, NavigatorHost()) }
                }.setReorderingAllowed(true).commitNow()
            }

            bottomNavigationController = HotwireBottomNavigationController(
                activity = this,
                view = bottomNavigationView,
                animateVisibilityChanges = false,
                lazyLoadTabs = true
            )
            bottomNavigationController.load(tabs)
        }
    }

    companion object {
        private const val SELECTED_TAB = 0
        private const val HIDDEN_TAB = 1
        private const val HIDDEN_START_LOCATION = "https://example.com/hidden"
        private const val PAGE_LOCATION = "https://example.com/page"
        private const val MODAL_LOCATION = "https://example.com/modal"
        private val SELECTED_TAB_ID = View.generateViewId()
        private val HIDDEN_TAB_ID = View.generateViewId()

        private val tabs = listOf(
            HotwireBottomTab(
                title = "Selected",
                iconResId = R.drawable.ic_back,
                configuration = NavigatorConfiguration("selected", "https://example.com/selected", SELECTED_TAB_ID)
            ),
            HotwireBottomTab(
                title = "Hidden",
                iconResId = R.drawable.ic_back,
                configuration = NavigatorConfiguration("hidden", HIDDEN_START_LOCATION, HIDDEN_TAB_ID)
            )
        )
    }
}
