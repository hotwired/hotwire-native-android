package dev.hotwire.core.turbo.session

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.util.SparseArray
import android.webkit.HttpAuthHandler
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebResourceErrorCompat
import androidx.webkit.WebViewClientCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature.VISUAL_STATE_CALLBACK
import androidx.webkit.WebViewFeature.isFeatureSupported
import dev.hotwire.core.config.Hotwire
import dev.hotwire.core.files.delegates.FileChooserDelegate
import dev.hotwire.core.files.delegates.GeolocationPermissionDelegate
import dev.hotwire.core.files.delegates.WebViewPermissionDelegate
import dev.hotwire.core.logging.logDebug
import dev.hotwire.core.logging.logWarning
import dev.hotwire.core.security.JavascriptChannel
import dev.hotwire.core.security.JavascriptMessage
import dev.hotwire.core.security.booleanAt
import dev.hotwire.core.security.intAt
import dev.hotwire.core.security.isTrustedForNativeAccess
import dev.hotwire.core.security.stringAt
import dev.hotwire.core.turbo.errors.HttpError
import dev.hotwire.core.turbo.errors.LoadError
import dev.hotwire.core.turbo.errors.WebError
import dev.hotwire.core.turbo.errors.WebSslError
import dev.hotwire.core.turbo.http.HotwireHttpClient
import dev.hotwire.core.turbo.http.HttpRepository
import dev.hotwire.core.turbo.offline.OfflineHttpRepository
import dev.hotwire.core.turbo.offline.OfflinePreCacheRequest
import dev.hotwire.core.turbo.offline.OfflineRequestHandler
import dev.hotwire.core.turbo.offline.OfflineWebViewRequestInterceptor
import dev.hotwire.core.turbo.util.isHttpGetRequest
import dev.hotwire.core.turbo.util.runOnUiThread
import dev.hotwire.core.turbo.visit.Visit
import dev.hotwire.core.turbo.visit.VisitAction
import dev.hotwire.core.turbo.visit.VisitOptions
import dev.hotwire.core.turbo.webview.HotwireWebView
import dev.hotwire.core.turbo.webview.WebViewInfo
import dev.hotwire.core.turbo.webview.WebViewVersionCompatibility
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import java.util.Date

// This needs to match whatever is set in turbo.js
private const val turboSessionChannelName = "TurboSessionChannel"

/**
 * This class is primarily responsible for managing an instance of an Android WebView that will
 * be shared between destinations.
 *
 * @property sessionName An arbitrary name to be used as an identifier for a given session.
 * @property activity The activity to which the session will be bound to.
 * @property webView An instance of a [HotwireWebView] to be shared/managed.
 */
@Suppress("unused")
class Session(
    internal val sessionName: String,
    private val activity: AppCompatActivity,
    val webView: HotwireWebView
) {
    internal var coldBootVisitIdentifier = ""
    internal var previousOverrideUrlTime = 0L
    internal var isColdBooting = false
    internal var visitPending = false
    internal var restorationIdentifiers = SparseArray<String>()
    internal val context: Context = activity.applicationContext
    internal val httpRepository = HttpRepository()
    internal val offlineHttpRepository = OfflineHttpRepository(activity.lifecycleScope)
    internal val offlineRequestInterceptor = OfflineWebViewRequestInterceptor(this)
    internal val turboSessionChannel = JavascriptChannel(turboSessionChannelName, ::dispatchTurboSessionMessage)

    // User accessible

    /**
     * The current visit for the current destination.
     */
    var currentVisit: Visit? = null
        internal set

    /**
     * Provides the status of whether Turbo is initialized and ready for use.
     */
    var isReady = false
        internal set

    /**
     * Specifies whether the render process is gone for the WebView instance. If the
     * render process is gone, this Session and its WebView cannot be reused and must
     * be recreated.
     */
    var isRenderProcessGone = false
        internal set

    /**
     * The delegate that handles WebView-requested file chooser requests.
     */
    val fileChooserDelegate = FileChooserDelegate(this)

    /**
     * The delegate the handles WebView-requested geolocation permission requests.
     */
    val geolocationPermissionDelegate = GeolocationPermissionDelegate(this)

    /**
     * The delegate that handles WebView-issued [android.webkit.PermissionRequest]s
     * for media-capture resources. Currently audio-only.
     */
    val webViewPermissionDelegate = WebViewPermissionDelegate(this)

    init {
        initializeWebView()
        HotwireHttpClient.enableCachingWith(context)
        fileChooserDelegate.deleteCachedFiles()
    }

    // Public

    /**
     * Fetches a given location and returns the response to the [OfflineRequestHandler]
     * Allows an offline cache to contain specific items instead of solely relying on visited items.
     *
     * @param location Location to cache.
     */
    fun preCacheLocation(location: String) {
        val requestHandler = checkNotNull(Hotwire.config.offlineRequestHandler) {
            "An offline request handler must be provided to pre-cache $location"
        }

        offlineHttpRepository.preCache(
            requestHandler, OfflinePreCacheRequest(
                url = location, userAgent = Hotwire.config.userAgentWithWebViewDefault(context)
            )
        )
    }

    /**
     * Resets this session to a cold boot state. The first subsequent visit after resetting will
     * execute a full cold boot (reloading of all resources).
     */
    fun reset() {
        logEvent("reset")
        currentVisit?.identifier = ""
        coldBootVisitIdentifier = ""
        restorationIdentifiers.clear()
        visitPending = false
        isReady = false
        isColdBooting = false
    }

    fun visit(visit: Visit) {
        this.currentVisit = visit
        callback { it.visitLocationStarted(visit.location) }

        if (visit.reload) {
            reset()
        }

        when {
            isColdBooting -> visitPending = true
            isReady -> visitLocation(visit)
            else -> visitLocationAsColdBoot(visit)
        }
    }

    /**
     * Synthetically restore the WebView's current visit without using a cached snapshot or a
     * visit request. This is used when restoring a destination from the backstack,
     * but the WebView's current location hasn't changed from the destination's location.
     */
    fun restoreCurrentVisit(callback: SessionCallback): Boolean {
        val visit = currentVisit ?: return false
        val restorationIdentifier = restorationIdentifiers[visit.destinationIdentifier]

        if (!isReady || restorationIdentifier == null) {
            return false
        }

        logEvent("restoreCurrentVisit",
            "location" to visit.location,
            "visitIdentifier" to visit.identifier,
            "restorationIdentifier" to restorationIdentifier
        )

        visit.callback = callback
        visitRendered(visit.identifier)
        visitCompleted(visit.identifier, restorationIdentifier)

        webView.restoreCurrentVisit()

        return true
    }

    /**
     * Cache a snapshot of the current visit.
     */
    fun cacheSnapshot() {
        if (!isReady) return

        currentVisit?.let {
            logEvent("cacheSnapshot",
                "location" to it.location,
                "visitIdentifier" to it.identifier
            )

            webView.cacheSnapshot()
        }
    }

    fun removeCallback(callback: SessionCallback) {
        currentVisit?.let { visit ->
            if (visit.callback == callback) {
                visit.callback = null
            }
        }
    }

    // Callbacks from Turbo JS Core

    /**
     * Called by Turbo bridge when a new visit is proposed.
     *
     * @param location The location to visit.
     * @param options The options of the proposed visit.
     */
    internal fun visitProposedToLocation(location: String, options: VisitOptions) {
        logEvent("visitProposedToLocation", "location" to location, "options" to options)
        callback { it.visitProposedToLocation(location, options) }
    }

    private fun visitProposedToCrossOriginRedirect(
        location: String,
        redirectLocation: String,
        visitIdentifier: String
    ) {
        logEvent("visitProposedToCrossOriginRedirect",
            "location" to location,
            "redirectLocation" to redirectLocation,
            "visitIdentifier" to visitIdentifier
        )

        if (visitIdentifier == currentVisit?.identifier) {
            callback { it.visitProposedToCrossOriginRedirect(redirectLocation) }
        }
    }

    /**
     * Called by Turbo bridge when a new visit proposal will refresh the
     * current page.
     *
     * @param location The location to visit.
     * @param options The options of the proposed visit.
     */
    internal fun visitProposalRefreshingPage(location: String, options: VisitOptions) {
        logEvent("visitProposalRefreshingPage", "location" to location, "options" to options)
    }

    /**
     * Called by Turbo bridge when a new visit proposal will scroll to an anchor
     * on the same page.
     *
     * @param location The location to visit.
     * @param options The options of the proposed visit.
     */
    internal fun visitProposalScrollingToAnchor(location: String, options: VisitOptions) {
        logEvent("visitProposalScrollingToAnchor", "location" to location, "options" to options)
    }

    /**
     * Called by Turbo bridge when a new visit has just started.
     *
     * @param visitIdentifier A unique identifier for the visit.
     * @param visitHasCachedSnapshot Whether the visit has a cached snapshot available.
     * @param location The location being visited.
     */
    internal fun visitStarted(visitIdentifier: String, visitHasCachedSnapshot: Boolean,
                     visitIsPageRefresh: Boolean, location: String
    ) {
        logEvent(
            "visitStarted", "location" to location,
            "visitIdentifier" to visitIdentifier,
            "visitHasCachedSnapshot" to visitHasCachedSnapshot,
            "visitIsPageRefresh" to visitIsPageRefresh
        )

        currentVisit?.identifier = visitIdentifier
    }

    /**
     * Called by Turbo bridge when the HTTP request has started.
     *
     * @param visitIdentifier A unique identifier for the visit.
     */
    internal fun visitRequestStarted(visitIdentifier: String) {
        logEvent("visitRequestStarted", "visitIdentifier" to visitIdentifier)
    }

    /**
     * Called by Turbo bridge when the HTTP request has been completed.
     *
     * @param visitIdentifier A unique identifier for the visit.
     */
    internal fun visitRequestCompleted(visitIdentifier: String) {
        logEvent("visitRequestCompleted", "visitIdentifier" to visitIdentifier)
    }

    /**
     * Called by Turbo bridge when the HTTP request has failed.
     *
     * @param location The location of the failed visit.
     * @param visitIdentifier A unique identifier for the visit.
     * @param visitHasCachedSnapshot Whether the visit has a cached snapshot available.
     * @param statusCode The HTTP status code that caused the failure.
     */
    internal fun visitRequestFailedWithStatusCode(
        location: String,
        visitIdentifier: String,
        visitHasCachedSnapshot: Boolean,
        statusCode: Int
    ) {
        val visitError = HttpError.from(statusCode)

        logEvent(
            "visitRequestFailedWithStatusCode",
            "location" to location,
            "visitIdentifier" to visitIdentifier,
            "visitHasCachedSnapshot" to visitHasCachedSnapshot,
            "error" to visitError
        )

        if (visitIdentifier == currentVisit?.identifier) {
            callback { it.requestFailedWithError(visitHasCachedSnapshot, visitError) }
        }
    }

    /**
     * Called by Turbo bridge when a visit request fails with a non-HTTP status code, suggesting
     * it may be the result of a cross-origin redirect visit. Determining a cross-origin redirect
     * is not possible in javascript with the Fetch API due to CORS restrictions, so verify on
     * the native side. Propose a cross-origin redirect visit if a redirect is found, otherwise
     * fail the visit.
     *
     * @param location The original visit location requested.
     * @param visitIdentifier A unique identifier for the visit.
     * @param visitHasCachedSnapshot Whether the visit has a cached snapshot available.
     */
    internal fun visitRequestFailedWithNonHttpStatusCode(
        location: String,
        visitIdentifier: String,
        visitHasCachedSnapshot: Boolean
    ) {
        logEvent("visitRequestFailedWithNonHttpStatusCode",
            "location" to location,
            "visitIdentifier" to visitIdentifier,
            "visitHasCachedSnapshot" to visitHasCachedSnapshot
        )

        activity.lifecycleScope.launch {
            val redirectLocation = httpRepository.fetchCrossOriginRedirect(location)

            if (redirectLocation != null) {
                visitProposedToCrossOriginRedirect(
                    location = location,
                    redirectLocation = redirectLocation,
                    visitIdentifier = visitIdentifier
                )
            } else {
                visitRequestFailedWithStatusCode(
                    location = location,
                    visitIdentifier = visitIdentifier,
                    visitHasCachedSnapshot = visitHasCachedSnapshot,
                    statusCode = WebError.Unknown.errorCode
                )
            }
        }
    }

    /**
     * Called by Turbo bridge when the HTTP request has been completed.
     *
     * @param visitIdentifier A unique identifier for the visit.
     */
    internal fun visitRequestFinished(visitIdentifier: String) {
        logEvent("visitRequestFinished", "visitIdentifier" to visitIdentifier)

        currentVisit?.let { visit ->
            if (visitIdentifier == visit.identifier) {
                callback { it.visitRequestFinished() }
            }
        }
    }

    /**
     * Called by Turbo bridge once the page has been fully loaded by the WebView.
     *
     * @param restorationIdentifier A unique identifier for restoring the page and scroll position
     * from cache.
     */
    internal fun pageLoaded(restorationIdentifier: String) {
        logEvent("pageLoaded", "restorationIdentifier" to restorationIdentifier)

        currentVisit?.let { visit ->
            restorationIdentifiers.put(visit.destinationIdentifier, restorationIdentifier)
        }
    }

    /**
     * Called by Turbo bridge once the page has been fully rendered in the webView.
     *
     * @param visitIdentifier A unique identifier for the visit.
     */
    internal fun visitRendered(visitIdentifier: String) {
        logEvent("visitRendered", "visitIdentifier" to visitIdentifier)

        currentVisit?.let { visit ->
            if (visitIdentifier == coldBootVisitIdentifier || visitIdentifier == visit.identifier) {
                if (isFeatureSupported(VISUAL_STATE_CALLBACK)) {
                    postVisitVisualStateCallback(visitIdentifier)
                } else {
                    callback { it.visitRendered() }
                }
            }
        }
    }

    /**
     * Called by Turbo bridge when the visit is fully completed (request successful and
     * page rendered).
     *
     * @param visitIdentifier  A unique identifier for the visit.
     * @param restorationIdentifier A unique identifier for restoring the page and scroll position
     * from cache.
     */
    internal fun visitCompleted(visitIdentifier: String, restorationIdentifier: String) {
        logEvent(
            "visitCompleted",
            "visitIdentifier" to visitIdentifier,
            "restorationIdentifier" to restorationIdentifier
        )

        currentVisit?.let { visit ->
            if (visitIdentifier == visit.identifier) {
                restorationIdentifiers.put(visit.destinationIdentifier, restorationIdentifier)
                callback { it.visitCompleted(visit.completedOffline) }
            }
        }
    }

    /**
     * Called by Turbo bridge when a form submission has started.
     *
     * @param location The location of the form submission.
     */
    internal fun formSubmissionStarted(location: String) {
        logEvent(
            "formSubmissionStarted",
            "location" to location
        )

        currentVisit?.let {
            callback { it.formSubmissionStarted(location) }
        }
    }

    /**
     * Called by Turbo bridge when a form submission has finished.
     *
     * @param location The location of the form submission.
     */
    internal fun formSubmissionFinished(location: String) {
        logEvent(
            "formSubmissionFinished",
            "location" to location
        )

        currentVisit?.let {
            callback { it.formSubmissionFinished(location) }
        }
    }

    /**
     * Called when Turbo bridge detects that the page being visited has been invalidated,
     * typically by new resources in the the page HEAD.
     */
    internal fun pageInvalidated() {
        logEvent("pageInvalidated")

        currentVisit?.let { visit ->
            callback {
                it.pageInvalidated()
                visit(visit.copy(reload = true))
            }
        }
    }

    /**
     * Sets internal flags that indicate whether Turbo in the WebView is ready for use.
     *
     * @param isReady
     */
    internal fun turboIsReady(isReady: Boolean) {
        logEvent("turboIsReady", "isReady" to isReady)

        currentVisit?.let { visit ->
            this.isReady = isReady
            this.isColdBooting = false

            if (!isReady) {
                reset()

                val visitError = LoadError.NotReady
                logEvent("turboIsNotReady", "error" to visitError)

                callback { it.requestFailedWithError(false, visitError) }
                return
            }

            // Check if a visit was requested while cold
            // booting. If so, visit the pending location.
            when (visitPending) {
                true -> visitPendingLocation(visit)
                else -> renderVisitForColdBoot()
            }
        }
    }

    /**
     * Sets internal flags indicating that Turbo did not properly initialize.
     */
    internal fun turboFailedToLoad() {
        val visitError = LoadError.NotPresent

        logEvent("turboFailedToLoad", "error" to visitError)
        reset()
        callback { it.onReceivedError(visitError) }
    }

    /**
     * Called when a touch starts, or when a touch ends while others are
     * still active, with whether any active touch prevents pull-to-refresh.
     */
    internal fun elementTouchStarted(preventsPullsToRefresh: Boolean) {
        webView.elementTouchPreventsPullsToRefresh = preventsPullsToRefresh
    }

    /**
     * Called when the last active touch has ended or was canceled.
     */
    internal fun elementTouchEnded() {
        webView.elementTouchPreventsPullsToRefresh = false
    }

    // Private

    private fun visitLocation(visit: Visit) {
        val restorationIdentifier = if (visit.options.action == VisitAction.RESTORE) {
            restorationIdentifiers[visit.destinationIdentifier]
        } else {
            null
        }

        // Only initiate a restore visit if a restorationIdentifier is available
        val options = if (visit.options.action == VisitAction.RESTORE && restorationIdentifier == null) {
            visit.options.copy(action = VisitAction.ADVANCE)
        } else {
            visit.options
        }

        logEvent(
            "visitLocation",
            "location" to visit.location,
            "options" to options,
            "restorationIdentifier" to (restorationIdentifier ?: "")
        )

        webView.visitLocation(visit.location, options, restorationIdentifier ?: "")
    }

    private fun visitLocationAsColdBoot(visit: Visit) {
        logEvent("visitLocationAsColdBoot", "location" to visit.location)
        isColdBooting = true

        // When a page is invalidated by Turbo, we need to reload the
        // same URL in the WebView. For a URL with an anchor, the WebView
        // sees a WebView.loadUrl() request as a same-page visit instead of
        // requesting a full page reload. To work around this, we call
        // WebView.reload(), which fully reloads the page for all URLs.
        if (visit.reload && webView.url == visit.location) {
            webView.reload()
        } else {
            webView.loadUrl(visit.location)
        }
    }

    private fun visitPendingLocation(visit: Visit) {
        logEvent("visitPendingLocation", "location" to visit.location)
        visitLocation(visit)
        visitPending = false
    }

    private fun renderVisitForColdBoot() {
        logEvent("renderVisitForColdBoot", "coldBootVisitIdentifier" to coldBootVisitIdentifier)
        webView.visitRenderedForColdBoot(coldBootVisitIdentifier)

        currentVisit?.let { visit ->
            callback { it.visitCompleted(visit.completedOffline) }
        }
    }

    /**
     * Updates to the DOM are processed asynchronously, so the changes may not immediately
     * be reflected visually by subsequent WebView.onDraw invocations. Use a VisualStateCallback
     * to be notified when the contents of the DOM are ready to be drawn.
     */
    private fun postVisitVisualStateCallback(visitIdentifier: String) {
        if (!isFeatureSupported(VISUAL_STATE_CALLBACK)) return

        context.runOnUiThread {
            WebViewCompat.postVisualStateCallback(webView, visitIdentifier.toRequestId()) { requestId ->
                logEvent("visitVisualStateComplete", "visitIdentifier" to visitIdentifier)

                if (visitIdentifier.toRequestId() == requestId) {
                    webView.requestLayout()
                    callback { it.visitRendered() }
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun initializeWebView() {
        val webViewInfo = Hotwire.webViewInfo(context)
        val requiredVersion = WebViewInfo.REQUIRED_WEBVIEW_VERSION

        logEvent(
            "WebView info",
            "package" to (webViewInfo.packageInfo?.packageName ?: ""),
            "type" to (webViewInfo.webViewTypeName),
            "version" to (webViewInfo.majorVersion ?: "")
        )

        if (WebViewVersionCompatibility.isOutdated(context, requiredVersion)) {
            logWarning(
                "WebView outdated",
                "The Chromium WebView installed on the device is outdated. Minimum version " +
                    "$requiredVersion is required for modern browsers in Rails 8. " +
                    "If you're using an emulator, ensure it has Play Services enabled and " +
                    "install the latest WebView version from the Play Store: " +
                    "${webViewInfo.playStoreWebViewAppUri}"
            )
        }

        webView.apply {
            turboSessionChannel.install(this)
            webChromeClient = WebChromeClient()
            webViewClient = TurboWebViewClient()
            initDownloadListener()
        }
    }

    private fun WebView.initDownloadListener() {
        setDownloadListener { url, _, _, _, _ ->
            logEvent("downloadListener", "location" to url)
            visitProposedToLocation(url, VisitOptions())
        }
    }

    private fun installBridge(location: String) {
        // Without the channel Turbo can never report back, so fail instead of
        // hanging.
        if (!turboSessionChannel.isInstalled) {
            logWarningEvent("bridgeInstallationBlockedForUnsupportedWebView")
            reset()
            callback { it.onReceivedError(LoadError.WebViewNotSupported) }
            return
        }

        if (!isTrustedForNativeAccess(location)) {
            logWarningEvent("bridgeInstallationBlockedForUntrustedOrigin", "location" to location)
            reset()
            callback { it.onReceivedError(LoadError.UntrustedOrigin(location)) }
            return
        }

        logEvent("installBridge", "location" to location)

        webView.installBridge {
            callback { it.onPageFinished(location) }
        }
    }

    private fun String.toRequestId(): Long {
        return hashCode().toLong()
    }

    private fun callback(action: (SessionCallback) -> Unit) {
        context.runOnUiThread {
            currentVisit?.callback?.let { callback ->
                if (callback.visitDestination().isActive()) {
                    action(callback)
                }
            }
        }
    }

    private fun dispatchTurboSessionMessage(message: JavascriptMessage) {
        with(message.args) {
            when (message.name) {
                "visitProposedToLocation" -> visitOptionsAt(1)?.let { visitProposedToLocation(stringAt(0), it) }
                "visitProposalRefreshingPage" -> visitOptionsAt(1)?.let { visitProposalRefreshingPage(stringAt(0), it) }
                "visitProposalScrollingToAnchor" -> visitOptionsAt(1)?.let { visitProposalScrollingToAnchor(stringAt(0), it) }
                "visitStarted" -> visitStarted(stringAt(0), booleanAt(1), booleanAt(2), stringAt(3))
                "visitRequestStarted" -> visitRequestStarted(stringAt(0))
                "visitRequestCompleted" -> visitRequestCompleted(stringAt(0))
                "visitRequestFailedWithStatusCode" -> visitRequestFailedWithStatusCode(stringAt(0), stringAt(1), booleanAt(2), intAt(3))
                "visitRequestFailedWithNonHttpStatusCode" -> visitRequestFailedWithNonHttpStatusCode(stringAt(0), stringAt(1), booleanAt(2))
                "visitRequestFinished" -> visitRequestFinished(stringAt(0))
                "pageLoaded" -> pageLoaded(stringAt(0))
                "visitRendered" -> visitRendered(stringAt(0))
                "visitCompleted" -> visitCompleted(stringAt(0), stringAt(1))
                "formSubmissionStarted" -> formSubmissionStarted(stringAt(0))
                "formSubmissionFinished" -> formSubmissionFinished(stringAt(0))
                "pageInvalidated" -> pageInvalidated()
                "turboIsReady" -> turboIsReady(booleanAt(0))
                "turboFailedToLoad" -> turboFailedToLoad()
                "elementTouchStarted" -> elementTouchStarted(booleanAt(0))
                "elementTouchEnded" -> elementTouchEnded()
                else -> logWarningEvent(
                    "javascriptMessageUnknown",
                    "channel" to turboSessionChannelName,
                    "name" to message.name
                )
            }
        }
    }

    // Turbo follows a redirect itself, then proposes its target with the response
    private fun JsonArray.visitOptionsAt(index: Int) = VisitOptions.fromJSON(stringAt(index))?.let {
        it.copy(isRedirect = it.response?.redirected == true)
    }

    private fun sessionAttributes(params: Array<out Pair<String, Any>>) =
        params.toMutableList().apply { add(0, "session" to sessionName) }

    private fun logEvent(event: String, vararg params: Pair<String, Any>) =
        logDebug(event, sessionAttributes(params))

    private fun logWarningEvent(event: String, vararg params: Pair<String, Any>) =
        logWarning(event, sessionAttributes(params))


    // Classes and objects

    private inner class TurboWebViewClient : WebViewClientCompat() {
        private var initialScaleChanged = false
        private var initialScale = 0f

        override fun onPageStarted(view: WebView, location: String, favicon: Bitmap?) {
            logEvent("onPageStarted", "location" to location)
            callback { it.onPageStarted(location) }
            coldBootVisitIdentifier = ""
            currentVisit?.identifier = ""
        }

        override fun onPageFinished(view: WebView, location: String) {
            if (coldBootVisitIdentifier == location.identifier()) {
                // If we got here, onPageFinished() has already been called for
                // this location so bail. It's common for onPageFinished()
                // to be called multiple times when the document has initially
                // loaded and then when resources like images finish loading.
                return
            }

            if (!isColdBooting) {
                // We can get here even when the page failed to load. If
                // onReceivedError() or onReceivedHttpError() are called,
                // they reset the session, so we're no longer cold booting.
                return
            }

            logEvent("onPageFinished", "location" to location, "progress" to view.progress)
            coldBootVisitIdentifier = location.identifier()
            currentVisit?.identifier = coldBootVisitIdentifier
            installBridge(location)
        }

        override fun doUpdateVisitedHistory(view: WebView, location: String?, isReload: Boolean) {
            super.doUpdateVisitedHistory(view, location, isReload)
            location?.let { callback { callback -> callback.onUpdateVisitedHistory(it) } }
        }

        override fun onPageCommitVisible(view: WebView, location: String) {
            super.onPageCommitVisible(view, location)
            logEvent("onPageCommitVisible", "location" to location, "progress" to view.progress)
        }

        override fun onScaleChanged(view: WebView, oldScale: Float, newScale: Float) {
            super.onScaleChanged(view, oldScale, newScale)
            logEvent("onScaleChanged", "oldScale" to oldScale, "newScale" to newScale)

            trackInitialScale(oldScale)

            if (isAtInitialScale(newScale)) {
                callback { it.onZoomReset(newScale) }
            } else {
                callback { it.onZoomed(newScale) }
            }
        }

        private fun trackInitialScale(scale: Float) {
            if (!initialScaleChanged) {
                initialScaleChanged = true
                initialScale = scale
            }
        }

        private fun isAtInitialScale(scale: Float): Boolean {
            return initialScale == scale
        }

        /**
         * Turbo will not call adapter.visitProposedToLocation in some cases,
         * like target=_blank or when the domain doesn't match. We still route those here.
         * This is only called when links within a webView are clicked and during a
         * redirect while cold booting.
         * http://stackoverflow.com/a/6739042/3280911
         */
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val location = request.url.toString()
            val isHttpRequest = request.isHttpGetRequest()
            val isColdBootRedirect = isHttpRequest && isColdBooting && currentVisit?.location != location
            val shouldOverride = isReady || isColdBootRedirect

            // Don't allow onPageFinished to process its
            // callbacks if a cold boot was blocked.
            if (isColdBootRedirect) {
                logEvent("coldBootRedirect", "location" to location)
                reset()
            }

            val willProposeVisit = isColdBootRedirect || shouldProposeThrottledVisit()
            if (shouldOverride && willProposeVisit) {
                // Replace the cold boot destination on a redirect
                // since the original url isn't visitable.
                val options = when (isColdBootRedirect) {
                    true -> VisitOptions(action = VisitAction.REPLACE, isRedirect = request.isRedirect)
                    else -> VisitOptions(action = VisitAction.ADVANCE, isRedirect = request.isRedirect)
                }
                visitProposedToLocation(location, options)
            }

            logEvent(
                "shouldOverrideUrlLoading",
                "location" to location,
                "shouldOverride" to shouldOverride,
                "isColdBootRedirect" to isColdBootRedirect,
                "willProposeVisit" to willProposeVisit
            )

            return shouldOverride
        }

        override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String) {
            callback { it.onReceivedHttpAuthRequest(handler, host, realm) }
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            return offlineRequestInterceptor.interceptRequest(request)
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceErrorCompat) {
            super.onReceivedError(view, request, error)

            if (request.isForMainFrame) {
                val visitError = WebError.from(error)

                logEvent("onReceivedError", "error" to visitError)
                reset()
                callback { it.onReceivedError(visitError) }
            }
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
            super.onReceivedHttpError(view, request, errorResponse)

            if (request.isForMainFrame) {
                val visitError = HttpError.from(errorResponse)

                logEvent("onReceivedHttpError", "error" to visitError)
                reset()
                callback { it.onReceivedError(visitError) }
            }
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            super.onReceivedSslError(view, handler, error)
            handler.cancel()

            val visitError = WebSslError.from(error)
            logEvent("onReceivedSslError", "error" to visitError, "url" to error.url)

            if (currentVisit?.location == error.url) {
                reset()
                callback { it.onReceivedError(visitError) }
            }
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            logEvent("onRenderProcessGone", "didCrash" to detail.didCrash())

            if (view == webView) {
                // Set a flag if the WebView render process is gone so we
                // can avoid using this session any further in the app.
                isRenderProcessGone = true

                // Note: The render process can be gone even if a visit
                // hasn't been performed yet in this WebView instance.
                callback { it.onRenderProcessGone() }
            }

            return true
        }

        /**
         * Prevents firing twice in a row within a few milliseconds of each other, which
         * happens sometimes. So we check for a slight delay between requests, which is
         * plenty of time to allow for a user to click the same link again.
         */
        private fun shouldProposeThrottledVisit(): Boolean {
            val limit = 500
            val currentTime = Date().time

            return (currentTime - previousOverrideUrlTime > limit).also {
                previousOverrideUrlTime = currentTime
            }
        }

        private fun String.identifier(): String {
            return hashCode().toString()
        }
    }
}
