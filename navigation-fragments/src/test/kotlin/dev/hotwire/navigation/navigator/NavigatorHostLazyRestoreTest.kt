package dev.hotwire.navigation.navigator

import android.os.Bundle
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import androidx.fragment.app.FragmentContainerView
import dev.hotwire.navigation.activities.HotwireActivity
import dev.hotwire.navigation.fragments.HotwireWebFragment
import dev.hotwire.navigation.views.HotwireSwipeRefreshLayout
import dev.hotwire.navigation.R
import org.assertj.core.api.Assertions.assertThat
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
        controller = Robolectric.buildActivity(TabsActivity::class.java).setup()
        idle()
    }

    @Test
    fun `a lazy tab that was never selected stays unloaded after a restore`() {
        restore()

        assertThat(hiddenTab.isGraphInitialized).isFalse()
        assertThat(hiddenTab.childFragmentManager.fragments).isEmpty()
    }

    @Test
    fun `a page in a restored hidden tab can navigate`() {
        select(HIDDEN_TAB_ID)
        restore()

        hiddenTab.navigator.route(PAGE_LOCATION)
        idle()

        assertThat(hiddenTab.navigator.location).isEqualTo(PAGE_LOCATION)
        assertThat(hiddenTab.navigator.previousLocation).isEqualTo(HIDDEN_START_LOCATION)
    }

    @Test
    fun `a hidden tab keeps its back stack and its WebView when it's restored more than once`() {
        select(HIDDEN_TAB_ID)
        hiddenTab.navigator.route(PAGE_LOCATION)
        idle()

        restore()
        restore()
        select(HIDDEN_TAB_ID)

        assertThat(hiddenTab.navigator.location).isEqualTo(PAGE_LOCATION)
        assertThat(hiddenTab.navigator.previousLocation).isEqualTo(HIDDEN_START_LOCATION)
        val page = hiddenTab.navigator.currentDestination as HotwireWebFragment
        val refreshLayout = page.requireView().findViewById<HotwireSwipeRefreshLayout>(R.id.hotwire_webView_container)
        assertThat(hiddenTab.navigator.session.webView.parent).isSameAs(refreshLayout.webViewContainer)
    }

    private fun select(hostId: Int) {
        activity.delegate.setCurrentNavigator(activity.navigatorConfigurations().first { it.navigatorHostId == hostId })
        idle()
    }

    private fun restore() {
        controller.recreate()
        idle()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    class TabsActivity : HotwireActivity() {
        fun host(id: Int) = supportFragmentManager.findFragmentById(id) as NavigatorHost

        override fun navigatorConfigurations() = listOf(
            NavigatorConfiguration("selected", "https://example.com/selected", SELECTED_TAB_ID),
            NavigatorConfiguration("hidden", HIDDEN_START_LOCATION, HIDDEN_TAB_ID)
        )

        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(androidx.appcompat.R.style.Theme_AppCompat_Light_NoActionBar)
            super.onCreate(savedInstanceState)
            delegate.setLazyNavigatorHosts(listOf(SELECTED_TAB_ID, HIDDEN_TAB_ID))
            setContentView(LinearLayout(this).apply {
                addView(FragmentContainerView(context).apply { id = SELECTED_TAB_ID })
                addView(FragmentContainerView(context).apply { id = HIDDEN_TAB_ID })
            })

            if (savedInstanceState == null) {
                supportFragmentManager.beginTransaction()
                    .add(SELECTED_TAB_ID, NavigatorHost())
                    .add(HIDDEN_TAB_ID, NavigatorHost())
                    .commitNow()
            }
        }
    }

    companion object {
        private const val HIDDEN_START_LOCATION = "https://example.com/hidden"
        private const val PAGE_LOCATION = "https://example.com/page"
        private val SELECTED_TAB_ID = View.generateViewId()
        private val HIDDEN_TAB_ID = View.generateViewId()
    }
}
