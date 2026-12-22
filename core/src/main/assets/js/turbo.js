(() => {
  const TURBO_LOAD_TIMEOUT = 4000
  const SCROLL_RESTORATION_TIMEOUT = 1000

  // TurboSessionChannel is injected by the native side via WebViewCompat.addWebMessageListener().
  const TurboSession = new Proxy({}, {
    get: (_, name) => (...args) =>
      window.TurboSessionChannel.postMessage(JSON.stringify({ name, args }))
  })

  // Bridge between Turbo JS and native code. Built for Turbo 7
  // with backwards compatibility for Turbolinks 5
  class TurboNative {
    registerAdapter() {
      if (window.Turbo) {
        Turbo.registerAdapter(this)
        TurboSession.turboIsReady(true)
      } else if (window.Turbolinks) {
        Turbolinks.controller.adapter = this
        TurboSession.turboIsReady(true)
      } else {
        throw new Error("Failed to register the TurboNative adapter")
      }
    }

    pageLoaded() {
      let restorationIdentifier = ""

      if (window.Turbo) {
        restorationIdentifier = Turbo.navigator.restorationIdentifier
      } else if (window.Turbolinks) {
        restorationIdentifier = Turbolinks.controller.restorationIdentifier
      }

      this.afterNextRepaint(function() {
        TurboSession.pageLoaded(restorationIdentifier)
      })
    }

    pageLoadFailed() {
      TurboSession.turboFailedToLoad()
    }

    visitLocationWithOptionsAndRestorationIdentifier(location, optionsJSON, restorationIdentifier) {
      let options = JSON.parse(optionsJSON)
      let action = options.action

      if (window.Turbo) {
        this.updateRenderedLocationBeforeVisit(new URL(location))

        if (Turbo.navigator.locationWithActionIsSamePage(new URL(location), action)) {
          // Skip the same-page anchor scrolling behavior for visits initiated from the native
          // side. The page content may be stale and we want a fresh request from the network.
          Turbo.navigator.startVisit(location, restorationIdentifier, { "action": "replace" })
        } else {
          Turbo.navigator.startVisit(location, restorationIdentifier, options)
        }
      } else if (window.Turbolinks) {
        if (Turbolinks.controller.startVisitToLocationWithAction) {
          // Turbolinks 5
          Turbolinks.controller.startVisitToLocationWithAction(location, action, restorationIdentifier)
        } else {
          // Turbolinks 5.3
          Turbolinks.controller.startVisitToLocation(location, restorationIdentifier, options)
        }
      }
    }

    updateRenderedLocationBeforeVisit(newLocation) {
      // Turbo doesn't notice when the page changes its own URL with history.replaceState(). Going
      // back to the page restores the changed URL, so its snapshot needs to be cached under it.
      const { view, location } = Turbo.navigator
      const isRendered = view.lastRenderedLocation?.href === location?.href
      const isRefresh = newLocation.href === location?.href

      if (isRendered && !isRefresh && location && location.href !== window.location.href) {
        view.lastRenderedLocation = new URL(window.location.href)
      }
    }

    restoreCurrentVisit() {
      // A synthetic "restore" visit to the currently rendered location can occur when
      // visiting a web -> native -> back to web screen. In this situation, the connect()
      // callback (from Stimulus) in bridge component controllers will not be called,
      // since they are already connected. We need to notify the web bridge library
      // that the webview has been reattached to manually trigger connect() and notify
      // the native app so the native bridge component view state can be restored.
      document.dispatchEvent(new Event("native:restore"))
    }

    cacheSnapshot() {
      if (window.Turbo) {
        Turbo.session.view.cacheSnapshot()
      }
    }

    // Current visit

    issueRequestForVisitWithIdentifier(identifier) {
      if (identifier == this.currentVisit.identifier) {
        this.currentVisit.issueRequest()
      }
    }

    changeHistoryForVisitWithIdentifier(identifier) {
      if (identifier == this.currentVisit.identifier) {
        this.currentVisit.changeHistory()
      }
    }

    loadCachedSnapshotForVisitWithIdentifier(identifier) {
      if (identifier == this.currentVisit.identifier) {
        this.currentVisit.loadCachedSnapshot()
      }
    }

    loadResponseForVisitWithIdentifier(identifier) {
      if (identifier == this.currentVisit.identifier) {
        this.currentVisit.loadResponse()
      }
    }

    cancelVisitWithIdentifier(identifier) {
      if (identifier == this.currentVisit.identifier) {
        this.currentVisit.cancel()
      }
    }

    visitRenderedForColdBoot(visitIdentifier) {
      this.afterNextRepaint(function() {
          TurboSession.visitRendered(visitIdentifier)
      })
    }

    // Adapter interface

    visitProposedToLocation(location, options) {
      if (window.Turbo && Turbo.navigator.locationWithActionIsSamePage(location, options.action)) {
        // Scroll to the anchor on the page
        TurboSession.visitProposalScrollingToAnchor(location.toString(), JSON.stringify(options))
        Turbo.navigator.view.scrollToAnchorFromLocation(location)
      } else if (window.Turbo && Turbo.navigator.location?.href === location.href) {
        // Refresh the page without native proposal
        TurboSession.visitProposalRefreshingPage(location.toString(), JSON.stringify(options))
        this.visitLocationWithOptionsAndRestorationIdentifier(location, JSON.stringify(options), Turbo.navigator.restorationIdentifier)
      } else {
        // Propose the visit
        TurboSession.visitProposedToLocation(location.toString(), JSON.stringify(options))
      }
    }

    // Turbolinks 5
    visitProposedToLocationWithAction(location, action) {
      this.visitProposedToLocation(location, { action })
    }

    visitStarted(visit) {
      this.scrollRestoration?.abort()
      TurboSession.visitStarted(visit.identifier, visit.hasCachedSnapshot(), visit.isPageRefresh || false, visit.location.toString())
      this.currentVisit = visit
      // Load the snapshot first, like Turbo's own adapter. After a redirect, the response is
      // already available, and the older snapshot must not replace it.
      this.loadCachedSnapshotForVisitWithIdentifier(visit.identifier)
      this.issueRequestForVisitWithIdentifier(visit.identifier)
      this.changeHistoryForVisitWithIdentifier(visit.identifier)
    }

    visitRequestStarted(visit) {
      TurboSession.visitRequestStarted(visit.identifier)
    }

    visitRequestCompleted(visit) {
      TurboSession.visitRequestCompleted(visit.identifier)
      this.loadResponseForVisitWithIdentifier(visit.identifier)
    }

    visitRequestFailedWithStatusCode(visit, statusCode) {
      const location = visit.location.toString()

      // Non-HTTP status codes are sent by Turbo for network failures, including
      // cross-origin fetch redirect attempts. For non-HTTP status codes, pass to
      // the native side to determine whether a cross-origin redirect visit should
      // be proposed.
      if (statusCode <= 0) {
        TurboSession.visitRequestFailedWithNonHttpStatusCode(location, visit.identifier, visit.hasCachedSnapshot())
      } else {
        TurboSession.visitRequestFailedWithStatusCode(location, visit.identifier, visit.hasCachedSnapshot(), statusCode)
      }
    }

    visitRequestFinished(visit) {
      TurboSession.visitRequestFinished(visit.identifier)
    }

    visitRendered(visit) {
      this.restoreScrollPositionAfterResize(visit)

      this.afterNextRepaint(function() {
        TurboSession.visitRendered(visit.identifier)
      })
    }

    visitCompleted(visit) {
      this.afterNextRepaint(function() {
        TurboSession.visitCompleted(visit.identifier, visit.restorationIdentifier)
      })
    }

    formSubmissionStarted(formSubmission) {
      TurboSession.formSubmissionStarted(formSubmission.location.toString())
    }

    formSubmissionFinished(formSubmission) {
      TurboSession.formSubmissionFinished(formSubmission.location.toString())
    }

    pageInvalidated() {
      TurboSession.pageInvalidated()
    }

    linkPrefetchingIsEnabledForLocation(location) {
      // Disable link prefetching since it can be activated by link taps. We
      // don't want to prefetch links that may correspond to native screens.
      return false
    }

    // Private

    // When a modal closes, the page under it can be restored before the WebView has the page's
    // height again. A WebView that's too tall can't scroll as far, so the position is cut short.
    // Scroll again when the height changes, unless the page has moved or been left since.
    restoreScrollPositionAfterResize(visit) {
      const position = visit.action == "restore" && visit.restorationData?.scrollPosition
      const isRestored = () => Math.abs(window.scrollY - position.y) < 1
      if (!position || isRestored()) return

      const restoration = this.scrollRestoration = new AbortController()
      let lastScrollY = window.scrollY

      window.addEventListener("resize", () => {
        if (window.scrollY != lastScrollY) return restoration.abort()

        window.scrollTo(position.x, position.y)
        lastScrollY = window.scrollY
        if (isRestored()) restoration.abort()
      }, { signal: restoration.signal })

      setTimeout(() => restoration.abort(), SCROLL_RESTORATION_TIMEOUT)
    }

    afterNextRepaint(callback) {
      if (document.hidden) {
        callback()
      } else {
        requestAnimationFrame(function() {
          requestAnimationFrame(callback)
        })
      }
    }
  }

  // Touch detection, allowing vertically scrollable elements
  // to scroll properly without triggering pull-to-refresh.
  // Every active touch is considered, so a multi-touch gesture
  // is prevented for as long as any of its touches should be.

  const touchesChanged = (event) => {
    const touches = Array.from(event.touches)

    if (touches.length === 0) {
      TurboSession.elementTouchEnded()
    } else {
      TurboSession.elementTouchStarted(touches.some(touchPreventsPullToRefresh))
    }
  }

  const touchPreventsPullToRefresh = (touch) => {
    var element = touch.target

    while (element) {
      const canScroll = element.scrollHeight > element.clientHeight
      const overflowY = window.getComputedStyle(element).overflowY
      const isScrollable = canScroll && (overflowY === "scroll" || overflowY === "auto")
      const preventPullToRefresh = !!element.closest("[data-native-prevent-pull-to-refresh]")

      if (isScrollable || preventPullToRefresh) {
        return true
      }

      element = element.parentElement
    }

    return false
  }

  // Setup and register adapter

  window.turboNative = new TurboNative()

  const setup = function() {
    window.turboNative.registerAdapter()
    window.turboNative.pageLoaded()

    document.removeEventListener("turbo:load", setup)
    document.removeEventListener("turbolinks:load", setup)

    document.addEventListener("touchstart", touchesChanged)
    document.addEventListener("touchend", touchesChanged)
    document.addEventListener("touchcancel", touchesChanged)
  }

  const setupOnLoad = () => {
    document.addEventListener("turbo:load", setup)
    document.addEventListener("turbolinks:load", setup)

    setTimeout(() => {
      if (!window.Turbo && !window.Turbolinks) {
        TurboSession.turboIsReady(false)
        window.turboNative.pageLoadFailed()
      }
    }, TURBO_LOAD_TIMEOUT)
  }

  if (window.Turbo || window.Turbolinks) {
    setup()
  } else {
    setupOnLoad()
  }
})()
