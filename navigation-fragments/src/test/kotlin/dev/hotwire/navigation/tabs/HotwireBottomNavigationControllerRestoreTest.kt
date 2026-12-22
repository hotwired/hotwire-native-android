package dev.hotwire.navigation.tabs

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
import dev.hotwire.navigation.navigator.NavigatorConfiguration
import dev.hotwire.navigation.navigator.NavigatorHost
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
class HotwireBottomNavigationControllerRestoreTest {

    private lateinit var controller: ActivityController<TabsActivity>
    private val activity get() = controller.get()

    @Before
    fun setUp() {
        options = Options()
        loadPathConfiguration("json/modal-configuration.json")
    }

    @After
    fun tearDown() {
        loadPathConfiguration("json/empty-configuration.json")
    }

    @Test
    fun `shows the highlighted tab after a restore`() {
        launch()
        select(2)
        restore()

        assertSelected(2)
        assertThat(activity.selectedTabs).isEmpty()
    }

    @Test
    fun `shows the highlighted tab after a restore without lazy loading`() {
        options = Options(lazyLoadTabs = false)
        launch()
        select(2)
        restore()

        assertSelected(2)
    }

    @Test
    fun `only loads the highlighted tab after a restore`() {
        options = Options(selectedTabIndex = 1)
        launch()
        options = Options(selectedTabIndex = 0)
        restore()

        assertSelected(1)
        assertThat(activity.host(0).isGraphInitialized).isFalse()
    }

    @Test
    fun `hides the bottom navigation when the restored tab shows a modal`() {
        launch()
        select(2)
        activity.host(2).navigator.route("https://example.com/modal")
        idle()
        restore()

        assertSelected(2)
        assertThat(activity.bottomNavigationView.isVisible).isFalse()
    }

    @Test
    fun `loading the tabs again after a restore selects the provided tab`() {
        launch()
        select(2)
        restore()

        activity.bottomNavigationController.load(tabs, selectedTabIndex = 1)
        idle()

        assertSelected(1)
    }

    @Test
    fun `loading the tabs again while the Activity is stopped selects the provided tab`() {
        options = Options(lazyLoadTabs = false)
        launch()
        select(2)
        restore()

        controller.pause().stop()
        activity.bottomNavigationController.load(tabs, selectedTabIndex = 1)
        controller.restart().start().resume()
        idle()

        assertSelected(1)
    }

    @Test
    fun `selects the provided tab when the highlighted tab is gone after a restore`() {
        launch()
        select(2)
        options = Options(tabs = tabs.take(2))
        restore()

        assertThat(activity.bottomNavigationView.selectedItemId).isEqualTo(0)
        assertThat(activity.delegate.currentNavigator).isSameAs(activity.host(0).navigator)
    }

    @Test
    fun `selects the provided tab when the highlighted tab is hidden after a restore`() {
        launch()
        select(2)
        options = Options(tabs = tabs.take(2) + tabs[2].copy(isVisible = false))
        restore()

        assertThat(visibleHostIds()).containsExactly(tabs[0].configuration.navigatorHostId)
    }

    @Test
    fun `selects the provided tab when the view doesn't save its state`() {
        options = Options(saveViewState = false)
        launch()
        select(2)
        restore()

        assertSelected(0)
    }

    private fun assertSelected(index: Int) {
        assertThat(activity.bottomNavigationView.selectedItemId).isEqualTo(index)
        assertThat(activity.delegate.currentNavigator).isSameAs(activity.host(index).navigator)
        assertThat(visibleHostIds()).containsExactly(tabs[index].configuration.navigatorHostId)
    }

    private fun visibleHostIds() = tabs.map { it.configuration.navigatorHostId }.filter {
        activity.findViewById<View>(it).isVisible
    }

    private fun loadPathConfiguration(assetFilePath: String) {
        Hotwire.loadPathConfiguration(
            context = ApplicationProvider.getApplicationContext(),
            location = PathConfiguration.Location(assetFilePath = assetFilePath)
        )
    }

    private fun launch() {
        controller = Robolectric.buildActivity(TabsActivity::class.java).setup()
        idle()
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

    class Options(
        val tabs: List<HotwireBottomTab> = Companion.tabs,
        val selectedTabIndex: Int = 0,
        val lazyLoadTabs: Boolean = true,
        val saveViewState: Boolean = true
    )

    class TabsActivity : HotwireActivity() {
        lateinit var bottomNavigationView: BottomNavigationView
        lateinit var bottomNavigationController: HotwireBottomNavigationController
        val selectedTabs = mutableListOf<Int>()

        fun host(index: Int) =
            supportFragmentManager.findFragmentById(tabs[index].configuration.navigatorHostId) as NavigatorHost

        override fun navigatorConfigurations() = tabs.navigatorConfigurations

        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(com.google.android.material.R.style.Theme_Material3_Light_NoActionBar)
            super.onCreate(savedInstanceState)

            // Without an id, Android doesn't restore the highlighted tab. A generated id could
            // match the id of a tab's item view, which would replace the saved state.
            bottomNavigationView = BottomNavigationView(this).apply {
                id = android.R.id.tabs
                isSaveEnabled = options.saveViewState
            }
            setContentView(LinearLayout(this).apply {
                tabs.forEach { tab ->
                    addView(FragmentContainerView(context).apply { id = tab.configuration.navigatorHostId })
                }
                addView(bottomNavigationView)
            })

            if (savedInstanceState == null) {
                supportFragmentManager.beginTransaction().apply {
                    tabs.forEach { add(it.configuration.navigatorHostId, NavigatorHost()) }
                }.setReorderingAllowed(true).commitNow()
            }

            bottomNavigationController = HotwireBottomNavigationController(
                activity = this,
                view = bottomNavigationView,
                animateVisibilityChanges = false,
                lazyLoadTabs = options.lazyLoadTabs
            )
            bottomNavigationController.setOnTabSelectedListener { index, _ -> selectedTabs += index }
            bottomNavigationController.load(options.tabs, options.selectedTabIndex)
        }
    }

    companion object {
        private val tabs = List(3) {
            HotwireBottomTab(
                title = "Tab $it",
                iconResId = R.drawable.ic_back,
                configuration = NavigatorConfiguration("tab-$it", "https://example.com/tab-$it", View.generateViewId())
            )
        }

        private var options = Options()
    }
}
