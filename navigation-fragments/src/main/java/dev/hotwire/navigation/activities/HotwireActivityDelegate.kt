package dev.hotwire.navigation.activities

import androidx.activity.OnBackPressedCallback
import androidx.annotation.IdRes
import dev.hotwire.navigation.logging.logDebug
import dev.hotwire.navigation.navigator.Navigator
import dev.hotwire.navigation.navigator.NavigatorConfiguration
import dev.hotwire.navigation.navigator.NavigatorHost
import dev.hotwire.navigation.observers.HotwireActivityObserver

/**
 * Initializes the Activity for Hotwire navigation and provides all the hooks for an
 * Activity to communicate with Hotwire Native (and vice versa).
 *
 * @property activity The Activity to bind this delegate to.
 */
@Suppress("unused", "MemberVisibilityCanBePrivate")
class HotwireActivityDelegate(val activity: HotwireActivity) {
    private val navigatorHosts = mutableMapOf<Int, NavigatorHost>()
    private val lazyNavigatorHostIds = mutableSetOf<Int>()

    private val onBackPressedCallback = object : OnBackPressedCallback(enabled = true) {
        override fun handleOnBackPressed() {
            currentNavigator?.pop()
        }
    }

    private var currentNavigatorHostId = activity.navigatorConfigurations().first().navigatorHostId

    /**
     * Initializes the Activity with a BackPressedDispatcher that properly
     * handles Fragment navigation with the back button.
     */
    init {
        activity.lifecycle.addObserver(HotwireActivityObserver())
        activity.onBackPressedDispatcher.addCallback(
            owner = activity,
            onBackPressedCallback = onBackPressedCallback
        )
    }

    /**
     * Get the Activity's currently active [Navigator].
     *
     * Returns null if the navigator is not ready for navigation.
     */
    val currentNavigator: Navigator?
        get() {
            val host = navigatorHosts[currentNavigatorHostId]

            return if (host?.isReady() == true) {
                host.navigator
            } else {
                null
            }
        }


    /**
     * Sets the currently active navigator in your Activity. If you use multiple
     *  [NavigatorHost] instances in your app (such as for bottom tabs),
     *  you must update this whenever the current navigator changes.
     */
    fun setCurrentNavigator(configuration: NavigatorConfiguration) {
        logDebug("navigatorSetAsCurrent", listOf("navigator" to configuration.name))
        currentNavigatorHostId = configuration.navigatorHostId

        val navigatorHost = navigatorHosts[currentNavigatorHostId]
        if (navigatorHost != null) {
            navigatorHost.initControllerGraphIfNeeded()
            updateOnBackPressedCallback(navigatorHost)
        }
    }

    /**
     * Sets the given navigator hosts as lazy, meaning their start destination
     * won't be loaded until the host first becomes the current navigator (e.g.
     * when its bottom tab is first selected). Any host not marked as lazy, or
     * restored after it was loaded, is loaded as soon as its view is created.
     */
    internal fun setLazyNavigatorHosts(navigatorHostIds: Collection<Int>) {
        lazyNavigatorHostIds.clear()
        lazyNavigatorHostIds.addAll(navigatorHostIds)
    }

    internal fun registerNavigatorHost(host: NavigatorHost) {
        logDebug("navigatorRegistered", listOf("navigator" to host.navigator.configuration.name))

        if (navigatorHosts[host.id] !== host) {
            navigatorHosts[host.id] = host
            listenToDestinationChanges(host)

            if (currentNavigatorHostId == host.id) {
                updateOnBackPressedCallback(host)
            }

            // Load the host's start destination unless it's a lazy host that
            // isn't currently selected. Lazy hosts are loaded when they first
            // become the current navigator. A lazy host that Android restored
            // with its destinations is already loaded, and those destinations
            // can't navigate without the graph.
            val shouldLoad = host.id !in lazyNavigatorHostIds ||
                    currentNavigatorHostId == host.id ||
                    host.hasRestoredDestinations

            if (shouldLoad) {
                host.initControllerGraphIfNeeded()
            }
        }
    }

    internal fun unregisterNavigatorHost(host: NavigatorHost) {
        logDebug("navigatorUnregistered", listOf("navigator" to host.navigator.configuration.name))

        // A newer host instance can take over the same ID before this one is destroyed.
        if (navigatorHosts[host.id] === host) {
            navigatorHosts.remove(host.id)
        }
    }

    internal fun onNavigatorHostReady(host: NavigatorHost) {
        logDebug("navigatorReady", listOf("navigator" to host.navigator.configuration.name))
        activity.onNavigatorReady(host.navigator)
    }

    /**
     * Finds the registered navigator host associated with the provided resource ID.
     *
     * @param navigatorHostId
     * @return The [NavigatorHost] instance if it's view has been created and it has
     *  been registered with the Activity, otherwise `null`.
     */
    fun findNavigatorHost(@IdRes navigatorHostId: Int): NavigatorHost? {
        return navigatorHosts[navigatorHostId]
    }

    /**
     * Resets the sessions associated with all registered navigator hosts.
     * Hosts that haven't loaded their start destination yet are skipped.
     */
    fun resetSessions() {
        navigatorHosts.values
            .filter { it.isGraphInitialized }
            .forEach { it.navigator.session.reset() }
    }

    /**
     * Resets all registered navigators via [Navigator.reset].
     * Hosts that haven't loaded their start destination yet are skipped.
     */
    fun resetNavigators() {
        navigatorHosts.values
            .filter { it.isGraphInitialized }
            .forEach { it.navigator.reset() }
    }

    private fun listenToDestinationChanges(host: NavigatorHost) {
        host.navController.addOnDestinationChangedListener { controller, _, _ ->
            updateOnBackPressedCallback(host)
        }
    }

    private fun updateOnBackPressedCallback(host: NavigatorHost) {
        if (host.id == currentNavigatorHostId) {
            onBackPressedCallback.isEnabled = host.navController.previousBackStackEntry != null
        }
    }
}
