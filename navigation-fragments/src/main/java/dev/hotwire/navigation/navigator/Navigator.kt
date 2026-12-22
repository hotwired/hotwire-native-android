package dev.hotwire.navigation.navigator

import android.os.Bundle
import android.view.ViewGroup
import androidx.annotation.IdRes
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavOptions
import androidx.navigation.fragment.FragmentNavigator
import dev.hotwire.core.bridge.Bridge
import dev.hotwire.core.config.Hotwire
import dev.hotwire.core.security.hasSameOriginAs
import dev.hotwire.core.turbo.nav.Presentation
import dev.hotwire.core.turbo.nav.PresentationContext
import dev.hotwire.core.turbo.session.Session
import dev.hotwire.core.turbo.visit.VisitAction
import dev.hotwire.core.turbo.visit.VisitOptions
import dev.hotwire.core.turbo.visit.VisitProposal
import dev.hotwire.navigation.activities.HotwireActivity
import dev.hotwire.navigation.config.HotwireNavigation
import dev.hotwire.navigation.destinations.HotwireDestination
import dev.hotwire.navigation.destinations.HotwireDestinationAnimations
import dev.hotwire.navigation.destinations.HotwireDialogDestination
import dev.hotwire.navigation.fragments.HotwireWebFragment
import dev.hotwire.navigation.logging.logDebug
import dev.hotwire.navigation.routing.Router
import dev.hotwire.navigation.session.SessionModalResult
import dev.hotwire.navigation.session.SessionViewModel
import dev.hotwire.navigation.util.location
import kotlinx.coroutines.launch

class Navigator(
    val host: NavigatorHost,
    val configuration: NavigatorConfiguration,
    val activity: HotwireActivity
) {
    private val navController = host.navController
    private val heldNavigations = mutableListOf<() -> Unit>()

    /**
     * The currently active dialog destination on the backstack if present, otherwise null.
     * Dialog fragments are added to the Activity window and are not added directly to the
     * [NavigatorHost] childFragmentManager.
     */
    internal var currentDialogDestination: HotwireDialogDestination? = null

    /**
     * Retrieves the currently active [HotwireDestination] on the backstack.
     */
    val currentDestination: HotwireDestination?
        get() = currentDialogDestination as? HotwireDestination
            ?: if (isReady()) {
                host.childFragmentManager.primaryNavigationFragment as? HotwireDestination
            } else {
                null
            }

    /**
     * Gets the location for the current destination.
     */
    val location: String?
        get() = navController.currentBackStackEntry?.location

    /**
     * Gets the location for the previous destination on the backstack.
     */
    val previousLocation: String?
        get() = navController.previousBackStackEntry?.location

    /**
     * The [Session] instance that is shared with all destinations that are
     * hosted inside this [NavigatorHost]. It's replaced with a new instance
     * when its WebView's render process is gone, so don't keep a reference to
     * it or its WebView.
     */
    var session = createNewSession()
        private set

    /**
     * A WebView whose render process is gone cannot be reused, so replace the
     * [Session] and destroy the previous session's WebView.
     */
    internal fun replaceSessionIfRenderProcessGone() {
        if (!session.isRenderProcessGone) return

        logEvent("replaceSessionIfRenderProcessGone")

        val previousSession = session
        session = createNewSession()

        // Work the previous session started, such as a pending request, can
        // still finish, so don't let it notify the current destination.
        previousSession.currentVisit?.callback = null
        previousSession.destroyWebView()
    }

    /**
     * The session can't be used afterwards, so only call this when its
     * [NavigatorHost] is destroyed.
     */
    internal fun destroySession() {
        session.destroyWebView()
    }

    private fun Session.destroyWebView() {
        webView.apply {
            (parent as? ViewGroup)?.removeView(this)
            destroy()
        }
    }

    private fun createNewSession() = Session(
        sessionName = configuration.name,
        activity = activity,
        webView = Hotwire.config.makeCustomWebView(activity)
    ).also {
        // Initialize bridge with new WebView instance
        if (HotwireNavigation.registeredBridgeComponentFactories.isNotEmpty()) {
            Bridge.initialize(it.webView)
        }
    }

    internal fun shouldRouteToModalResult(result: SessionModalResult): Boolean {
        val rule = navigatorRuleFromModalResult(result)

        return rule.newNavigationMode != NavigatorMode.NONE
    }

    internal fun willRouteToNewDestinationWithModalResult(result: SessionModalResult): Boolean {
        val rule = navigatorRuleFromModalResult(result)

        return rule.newNavigationMode != NavigatorMode.NONE &&
                rule.newNavigationMode != NavigatorMode.REFRESH
    }

    /**
     * Returns whether the navigator and its host are ready for navigation. It is not
     * ready for navigation if the host view is not attached or the start destination
     * has not been created yet.
     */
    fun isReady(): Boolean {
        return host.isReady()
    }

    /**
     * Returns whether the current destination is the only backstack entry.
     */
    fun isAtStartDestination(): Boolean {
        return navController.previousBackStackEntry == null
    }

    /**
     * Pops the backstack to the previous destination.
     */
    fun pop() {
        navigateWhenReady {
            val dialogDestination = currentDialogDestination
            if (dialogDestination != null) {
                dialogDestination.closeDialog()
            } else {
                navController.popBackStack()
            }
        }
    }

    /**
     * Routes to the specified location. The resulting destination and its presentation
     * will be determined using the path configuration rules.
     *
     * @param location The location to navigate to.
     * @param options Visit options to apply to the visit. (optional)
     * @param bundle Bundled arguments to pass to the destination. (optional)
     * @param extras Extras that can be passed to enable Fragment specific behavior. (optional)
     */
    fun route(
        location: String,
        options: VisitOptions = VisitOptions(),
        bundle: Bundle? = null,
        extras: FragmentNavigator.Extras? = null
    ) {

        if (getRouteDecision(location, options, bundle) == Router.Decision.CANCEL) {
            return
        }

        val rule = NavigatorRule(
            location = location,
            visitOptions = options,
            bundle = bundle,
            navOptions = navOptions(location, options.action),
            extras = extras,
            pathConfiguration = Hotwire.config.pathConfiguration,
            navigatorName = configuration.name,
            controller = currentControllerForLocation(location)
        )

        logEvent(
            "navigate", "location" to rule.newLocation,
            "options" to options,
            "currentContext" to rule.currentPresentationContext,
            "newContext" to rule.newPresentationContext,
            "presentation" to rule.newPresentation
        )

        if (rule.newPresentation == Presentation.CLEAR_ALL) {
            clearAll { refreshStartDestination(rule) }
            return
        }

        when (rule.newNavigationMode) {
            NavigatorMode.DISMISS_MODAL -> {
                dismissModalContextWithResult(rule)
            }
            NavigatorMode.TO_MODAL -> {
                navigateToModalContext(rule)
            }
            NavigatorMode.IN_CONTEXT -> {
                navigateWithinContext(rule)
            }
            NavigatorMode.REFRESH -> {
                currentDestination?.refresh(displayProgress = false)
            }
            NavigatorMode.NONE -> {
                // Do nothing
            }
        }
    }

    /**
     * Clears the navigation backstack to the start destination.
     */
    fun clearAll(onCleared: () -> Unit = {}) {
        if (isAtStartDestination()) {
            onCleared()
            return
        }

        navigateWhenReady {
            // If a dialog is on top of the backstack, close it first
            if (currentDialogDestination != null) {
                currentDialogDestination = null
                navController.popBackStack()

                // The start destination is still started under the dialog, so tell it to
                // visit. Any other destination under it is removed, so it shouldn't visit.
                if (isAtStartDestination()) sessionViewModel().sendDialogResult()
            }

            while (!isAtStartDestination()) {
                navController.popBackStack()
            }

            onCleared()
        }
    }

    /**
     * Resets the [Navigator] along with its [NavigatorHost] and [Session] instance.
     * The entire navigation graph is reset to its original starting point.
     */
    fun reset(onReset: () -> Unit = {}) {
        navigateWhenReady {
            clearAll {
                session.reset()
                host.resetControllerGraph()

                if (host.view == null) {
                    onReset()
                } else {
                    host.requireView().post { onReset() }
                }
            }
        }
    }

    /**
     * Finds the registered navigator host associated with the provided resource ID.
     *
     * @param navigatorHostId
     * @return The [NavigatorHost] instance if it's view has been created and it has
     *  been registered with the Activity, otherwise `null`.
     */
    fun findNavigatorHost(@IdRes navigatorHostId: Int): NavigatorHost? {
        return activity.delegate.findNavigatorHost(navigatorHostId)
    }

    private fun navigateWhenReady(onReady: () -> Unit) {
        if (!canNavigateOrHold(onReady)) return

        val destination = currentDestination

        if (destination != null) {
            destination.onBeforeNavigation()
            destination.prepareNavigation {
                // The app can enter the background, or the host can be destroyed,
                // while the destination prepares.
                if (canNavigateOrHold(onReady)) onReady()
            }
        } else {
            onReady()
        }
    }

    /**
     * Returns whether the backstack can change now. The Navigation library
     * ignores changes after the app's state is saved in the background, so
     * [onReady] is held until the app returns. Later navigation is held behind
     * it, so everything still runs in order. It's dropped if the host is
     * destroyed, since there's nothing left to navigate.
     */
    private fun canNavigateOrHold(onReady: () -> Unit): Boolean {
        if (!host.isAdded) {
            logEvent("navigationDroppedForDestroyedHost")
            return false
        }

        if (!host.childFragmentManager.isStateSaved && heldNavigations.isEmpty()) return true

        heldNavigations.add(onReady)
        if (heldNavigations.size == 1) {
            host.lifecycleScope.launch {
                host.withResumed {
                    // Let the destinations finish resuming first
                    host.requireView().post { runHeldNavigations() }
                }
            }
        }
        return false
    }

    private fun runHeldNavigations() {
        val navigations = heldNavigations.toList()
        heldNavigations.clear()
        navigations.forEach { navigateWhenReady(it) }
    }

    private fun navigateWithinContext(rule: NavigatorRule) {
        logEvent(
            "navigateWithinContext",
            "location" to rule.newLocation,
            "presentation" to rule.newPresentation
        )

        when (rule.newPresentation) {
            Presentation.POP -> navigateWhenReady {
                if (rule.newLocationIsPrevious) {
                    rule.previousEntry?.let { passVisitToExistingDestination(rule, it) }
                }

                val isDialog = currentDialogDestination != null
                popBackStack(rule)

                // The fragment under a dialog is still started, so tell it to visit
                if (isDialog) sessionViewModel().sendDialogResult()
            }
            Presentation.REPLACE -> navigateWhenReady {
                popBackStack(rule)
                navigateToLocation(rule)
            }
            Presentation.PUSH -> navigateWhenReady {
                // Only permit one dialog instance on top of the stack
                if (currentDialogDestination != null) {
                    popBackStack(rule)
                }

                navigateToLocation(rule)
            }
            Presentation.REPLACE_ROOT -> navigateWhenReady {
                replaceRootLocation(rule)
            }
            else -> {
                throw IllegalStateException("Unexpected Presentation for navigating within context")
            }
        }
    }

    /**
     * Load the location that was asked for when returning to a destination, not
     * the URL its page changed to before it was left. After a redirect the
     * response is already here, so render it instead of requesting the page
     * again. A second request loses what the server shows only once, such as a
     * flash message.
     */
    private fun passVisitToExistingDestination(rule: NavigatorRule, entry: NavBackStackEntry) {
        val fragment = host.childFragmentManager.findFragmentByTag(entry.id)
        val isSameOrigin = rule.newLocation.hasSameOriginAs(entry.location.orEmpty())

        fragment?.arguments?.currentLocation = rule.newLocation.takeIf { isSameOrigin }
        (fragment as? HotwireDestination)?.fragmentViewModel?.visitResponse =
            rule.newVisitOptions.response.takeIf { isSameOrigin }
    }

    private fun refreshStartDestination(rule: NavigatorRule) {
        val entry = navController.currentBackStackEntry ?: return
        val destination = host.childFragmentManager.findFragmentByTag(entry.id) as? HotwireDestination ?: return

        // The start location can leave out the trailing slash, such as https://example.com
        val isStartLocation = rule.newLocation.removeSuffix("/") == entry.location?.removeSuffix("/")

        // A native destination can't render the response, so it always refreshes
        if (isStartLocation && destination is HotwireWebFragment) {
            passVisitToExistingDestination(rule, entry)
        }

        if (destination.fragmentViewModel.visitResponse == null) {
            destination.refresh(displayProgress = false)
        }
    }

    private fun navigateToModalContext(rule: NavigatorRule) {
        logEvent(
            "navigateToModalContext",
            "location" to rule.newLocation
        )

        when (rule.newPresentation) {
            Presentation.REPLACE -> navigateWhenReady {
                popBackStack(rule)
                navigateToLocation(rule)
            }
            else -> navigateWhenReady {
                navigateToLocation(rule)
            }
        }
    }

    private fun dismissModalContextWithResult(rule: NavigatorRule) {
        logEvent(
            "dismissModalContextWithResult",
            "location" to rule.newLocation,
            "uri" to rule.newDestinationUri,
            "presentation" to rule.newPresentation
        )

        navigateWhenReady {
            val isDialog = currentDialogDestination != null
            if (isDialog) {
                // Pop the backstack before sending the modal result, since the
                // underlying fragment is still active and will receive the
                // result immediately. This allows the modal result flow to
                // behave exactly like full screen fragments.
                popModalsFromBackStack(rule)
                sendModalResult(rule)
            } else {
                sendModalResult(rule)
                popModalsFromBackStack(rule)
            }
        }
    }

    private fun popModalsFromBackStack(rule: NavigatorRule) {
        do {
            popBackStack(rule)
        } while (
            rule.controller.currentBackStackEntry.isModalContext
        )
    }

    private fun popBackStack(rule: NavigatorRule) {
        logEvent(
            "popFromBackStack",
            "location" to rule.controller.currentBackStackEntry.location.orEmpty()
        )

        currentDialogDestination = null
        rule.controller.popBackStack()
    }

    private fun sendModalResult(rule: NavigatorRule) {
        // Save the modal result with VisitOptions so it can be retrieved
        // by the previous destination when the backstack is popped.
        sessionViewModel().sendModalResult(
            checkNotNull(rule.newModalResult)
        )
    }

    private fun navigatorRuleFromModalResult(result: SessionModalResult): NavigatorRule {
        return NavigatorRule(
            location = result.location,
            visitOptions = result.options,
            bundle = result.bundle,
            navOptions = navOptions(result.location, result.options.action),
            extras = null,
            pathConfiguration = Hotwire.config.pathConfiguration,
            navigatorName = configuration.name,
            controller = currentControllerForLocation(result.location)
        )
    }

    private fun replaceRootLocation(rule: NavigatorRule) {
        if (rule.newDestination == null) {
            logEvent(
                "replaceRootLocation",
                "location" to rule.newLocation,
                "error" to "No destination found",
                "uri" to rule.newDestinationUri
            )
            return
        }

        logEvent(
            "replaceRootLocation",
            "location" to rule.newLocation,
            "uri" to rule.newDestinationUri
        )
        sessionViewModel().saveVisitOptions(rule.newVisitOptions)
        rule.controller.navigate(rule.newDestination.id, rule.newBundle, rule.newNavOptions)
    }

    private fun navigateToLocation(rule: NavigatorRule) {
        // Save the VisitOptions so it can be retrieved by the next
        // destination. When response.responseHTML is present it is
        // too large to save directly within the args bundle.
        sessionViewModel().saveVisitOptions(rule.newVisitOptions)

        rule.newDestination?.let {
            logEvent(
                "navigateToLocation",
                "location" to rule.newLocation,
                "uri" to rule.newDestinationUri
            )
            rule.controller.navigate(it.id, rule.newBundle, rule.newNavOptions, rule.newExtras)
            return
        }

        logEvent(
            "navigateToLocation",
            "location" to rule.newLocation,
            "warning" to "No destination found",
            "uri" to rule.newDestinationUri
        )

        rule.newFallbackDestination?.let {
            logEvent(
                "navigateToLocation",
                "location" to rule.newLocation,
                "fallbackUri" to "${rule.newFallbackUri}"
            )
            rule.controller.navigate(it.id, rule.newBundle, rule.newNavOptions, rule.newExtras)
            return
        }

        logEvent(
            "navigateToLocation",
            "location" to rule.newLocation,
            "error" to "No fallback destination found"
        )
    }

    private fun currentControllerForLocation(location: String): NavController {
        val customNavigator = currentDestination?.customNavigatorForNavigation(location)
        return customNavigator?.navController ?: navController
    }

    private fun getRouteDecision(
        location: String,
        options: VisitOptions,
        bundle: Bundle?
    ): Router.Decision {
        val proposal = VisitProposal(
            location = location,
            options = options,
            properties = Hotwire.config.pathConfiguration.properties(location),
            bundle = bundle
        )

        val customDecision = currentDestination?.customRouteDecision(proposal)

        val decision = customDecision ?: HotwireNavigation.router.decideRoute(
            proposal = proposal,
            configuration = configuration,
            activity = activity
        )

        logEvent(
            "routeDecision",
            "location" to location,
            "decision" to decision
        )
        return decision
    }

    private fun navOptions(newLocation: String, action: VisitAction): NavOptions {
        val newPathProperties = Hotwire.config.pathConfiguration.properties(newLocation)
        val location = currentDestination?.location ?: ""

        val customOptions = currentDestination?.customNavigationOptions(
            newLocation = newLocation,
            newPathProperties = newPathProperties,
            action = action
        )

        return customOptions ?: HotwireDestinationAnimations.defaultNavOptions(
            currentPathProperties = Hotwire.config.pathConfiguration.properties(location),
            newPathProperties = newPathProperties,
            action = action
        )
    }

    private fun sessionViewModel() = SessionViewModel.get(
        sessionName = configuration.name,
        activity = activity
    )

    private val NavBackStackEntry?.isModalContext: Boolean
        get() = this?.arguments?.presentationContext == PresentationContext.MODAL

    private fun logEvent(event: String, vararg params: Pair<String, Any>) {
        val destinationName = currentDestination?.fragment?.javaClass?.simpleName
        val attributes = params.toMutableList().apply {
            add(0, "navigator" to configuration.name)
            add("currentFragment" to (destinationName ?: "NONE"))
        }
        logDebug(event, attributes)
    }
}
