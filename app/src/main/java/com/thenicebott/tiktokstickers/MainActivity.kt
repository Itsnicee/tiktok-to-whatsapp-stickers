package com.thenicebott.tiktokstickers

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebChromeClient
import android.webkit.WebViewClient
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.thenicebott.tiktokstickers.data.ImportStickerResult
import com.thenicebott.tiktokstickers.data.StickerLibraryRepository
import com.thenicebott.tiktokstickers.ui.library.LibraryActivity
import com.thenicebott.tiktokstickers.ui.navigation.AppSection
import com.thenicebott.tiktokstickers.ui.navigation.AppSectionNavigationView
import com.thenicebott.tiktokstickers.ui.packs.PacksActivity
import com.thenicebott.tiktokstickers.ui.settings.SettingsActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONTokener
import java.io.File

class MainActivity : ComponentActivity() {

    private lateinit var webView: WebView
    private lateinit var stickerGrid: RecyclerView
    private lateinit var panelTitle: TextView
    private lateinit var btnScan: MaterialButton
    private lateinit var btnAddToWhatsApp: MaterialButton
    private lateinit var statusText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var btnTogglePanel: MaterialButton
    private lateinit var resultsPanel: View
    private lateinit var btnReload: ImageButton
    private lateinit var btnMessages: MaterialButton
    private lateinit var destinationNavigation: AppSectionNavigationView
    private lateinit var btnSettings: ImageButton
    private lateinit var adapter: StickerThumbAdapter

    private var detectedUrls: List<String> = emptyList()
    private var pendingLibraryPackStickerIds: List<String> = emptyList()
    private var showingResults = false
    private var lastPageState: String? = null
    private var currentPageState: String? = null
    private var pendingRestoreNotice: String? = null
    private val pageProbeHandler = Handler(Looper.getMainLooper())
    private val pageProbe = object : Runnable {
        override fun run() {
            if (!isFinishing && ::webView.isInitialized && webView.visibility == View.VISIBLE) {
                probePageState()
                pageProbeHandler.postDelayed(this, PAGE_PROBE_INTERVAL_MS)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.webView)
        stickerGrid = findViewById(R.id.stickerGrid)
        panelTitle = findViewById(R.id.panelTitle)
        btnScan = findViewById(R.id.btnScan)
        btnAddToWhatsApp = findViewById(R.id.btnAddToWhatsApp)
        statusText = findViewById(R.id.statusText)
        progressBar = findViewById(R.id.progressBar)
        btnTogglePanel = findViewById(R.id.btnTogglePanel)
        resultsPanel = findViewById(R.id.resultsPanel)
        btnReload = findViewById(R.id.btnReload)
        btnMessages = findViewById(R.id.btnMessages)
        destinationNavigation = findViewById(R.id.destinationNavigation)
        btnSettings = findViewById(R.id.btnSettings)

        adapter = StickerThumbAdapter { count ->
            updatePrimaryImportAction(count)
        }
        stickerGrid.layoutManager = GridLayoutManager(this, 3)
        stickerGrid.adapter = adapter
        stickerGrid.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) updateStickerGridColumns()
        }
        updateStickerGridColumns()

        StickerPackRepository.loadPacks(this)

        setupWebView(savedInstanceState)

        btnScan.setOnClickListener { scanForStickers() }
        btnAddToWhatsApp.setOnClickListener {
            if (pendingLibraryPackStickerIds.isNotEmpty()) continueToPackageCreation()
            else saveSelectedToLibrary()
        }

        btnTogglePanel.setOnClickListener { showResults(!showingResults) }
        btnReload.setOnClickListener { webView.reload() }
        btnMessages.setOnClickListener { openMessages() }
        destinationNavigation.setCurrentSection(AppSection.IMPORT)
        destinationNavigation.setOnSectionSelectedListener { section ->
            when (section) {
                AppSection.IMPORT -> Unit
                AppSection.LIBRARY -> startActivity(Intent(this, LibraryActivity::class.java))
                AppSection.PACKS -> startActivity(Intent(this, PacksActivity::class.java))
            }
        }
        btnSettings.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    showingResults -> showResults(false)
                    webView.canGoBack() -> webView.goBack()
                    else -> finish()
                }
            }
        })

        if (savedInstanceState != null) {
            detectedUrls = savedInstanceState.getStringArrayList(STATE_CANDIDATES)?.toList().orEmpty()
            if (detectedUrls.isNotEmpty()) adapter.submitList(detectedUrls)
            showResults(savedInstanceState.getBoolean(STATE_SHOWING_RESULTS, false))
        } else showResults(false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putStringArrayList(STATE_CANDIDATES, ArrayList(detectedUrls))
        outState.putBoolean(STATE_SHOWING_RESULTS, showingResults)
        webView.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        if (::webView.isInitialized) startPageProbe()
    }

    override fun onPause() {
        pageProbeHandler.removeCallbacks(pageProbe)
        super.onPause()
    }

    override fun onDestroy() {
        pageProbeHandler.removeCallbacksAndMessages(null)
        if (::adapter.isInitialized) adapter.close()
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.destroy()
        }
        super.onDestroy()
    }

    private fun showResults(show: Boolean) {
        showingResults = show
        resultsPanel.visibility = if (show) View.VISIBLE else View.GONE
        webView.visibility = if (show) View.GONE else View.VISIBLE
        btnTogglePanel.text = if (show) "Volver al chat" else "Resultados (${detectedUrls.size})"
        if (show) pageProbeHandler.removeCallbacks(pageProbe) else startPageProbe()
    }

    private fun updateStickerGridColumns() {
        val manager = stickerGrid.layoutManager as? GridLayoutManager ?: return
        val availableWidth = stickerGrid.width - stickerGrid.paddingLeft - stickerGrid.paddingRight
        if (availableWidth <= 0) return
        val minimumTile = (96 * resources.displayMetrics.density).toInt()
        val columns = (availableWidth / minimumTile).coerceIn(2, 8)
        if (manager.spanCount != columns) manager.spanCount = columns
    }

    private fun setupWebView(savedInstanceState: Bundle?) {
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.allowFileAccess = false
        webView.settings.allowContentAccess = false
        webView.settings.useWideViewPort = true
        webView.settings.loadWithOverviewMode = true
        webView.settings.builtInZoomControls = true
        webView.settings.displayZoomControls = false
        webView.settings.javaScriptCanOpenWindowsAutomatically = false
        webView.settings.setSupportMultipleWindows(true)
        // The original desktop UA is the known configuration to compare against the
        // mobile-web regression. Set it before restoreState/loadUrl and on every Activity
        // recreation. It is intentionally centralized for review when TikTok/WebView changes.
        webView.settings.userAgentString = DESKTOP_USER_AGENT

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                if (request == null || !request.isForMainFrame) return false
                val action = TikTokNavigationPolicy.decide(request.url.toString(), request.isForMainFrame)
                if (BuildConfig.DEBUG) {
                    android.util.Log.d(
                        NAVIGATION_LOG_TAG,
                        "host=${request.url.host ?: "?"} scheme=${request.url.scheme} mainFrame=true redirect=${request.isRedirect} gesture=${request.hasGesture()} action=$action"
                    )
                }
                return when (action) {
                    TikTokNavigationPolicy.Action.ALLOW_IN_WEBVIEW -> false
                    TikTokNavigationPolicy.Action.BLOCK_INSTALL_FLOW -> {
                        statusText.text = "TikTok intentó abrir su instalación. Esa acción no está disponible aquí; pulsa Mensajes para volver."
                        true
                    }
                    TikTokNavigationPolicy.Action.BLOCK_EXTERNAL_SCHEME -> {
                        statusText.text = "Se bloqueó una apertura fuera de la app. Tu sesión sigue en TikTok; pulsa Mensajes para continuar."
                        true
                    }
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                probePageState()
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                lastPageState = null
                currentPageState = null
                statusText.text = "Cargando TikTok…"
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: android.webkit.WebResourceError?) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    lastPageState = "load_error:desktop"
                    currentPageState = "load_error"
                    statusText.text = "No se pudo cargar TikTok. Comprueba la conexión y pulsa Recargar. La biblioteca no se afecta."
                }
            }

            override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, response: android.webkit.WebResourceResponse?) {
                super.onReceivedHttpError(view, request, response)
                if (request?.isForMainFrame == true && response != null && response.statusCode >= 400) {
                    lastPageState = "http_error_${response.statusCode}:desktop"
                    currentPageState = "load_error"
                    statusText.text = "TikTok respondió con error ${response.statusCode}. Revisa la sesión o la conexión y pulsa Recargar."
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean {
                statusText.text = "TikTok pidió abrir otra ventana. Para conservar la sesión y evitar saltos a la tienda, usa la navegación Mensajes dentro de esta pantalla."
                return false
            }
        }

        val restored = if (savedInstanceState == null) null else webView.restoreState(savedInstanceState)
        if (restored == null) {
            webView.loadUrl(TikTokNavigationPolicy.MESSAGES_URL)
        } else if (TikTokNavigationPolicy.shouldRecoverRestoredUrl(webView.url)) {
            webView.clearHistory()
            pendingRestoreNotice = "Se recuperó la navegación de TikTok. La sesión y la biblioteca se conservaron."
            webView.loadUrl(TikTokNavigationPolicy.MESSAGES_URL)
        }
    }

    private fun openMessages() {
        if (currentPageState == "login") {
            statusText.text = "Termina el inicio de sesión o la verificación en esta página; no se recargó para conservar el flujo. Después pulsa Mensajes."
        } else if (TikTokNavigationPolicy.isMessagesUrl(webView.url)) {
            statusText.text = "Ya estás en Mensajes. Inicia sesión si aparece el acceso de TikTok; después abre una conversación."
        } else {
            lastPageState = null
            statusText.text = "Volviendo a Mensajes sin borrar la sesión…"
            webView.loadUrl(TikTokNavigationPolicy.MESSAGES_URL)
        }
    }

    private fun startPageProbe() {
        pageProbeHandler.removeCallbacks(pageProbe)
        pageProbeHandler.post(pageProbe)
    }

    private fun probePageState() {
        if (!::webView.isInitialized || isFinishing || webView.url == null || currentPageState == "load_error") return
        webView.evaluateJavascript(PAGE_STATE_SCRIPT) { encoded ->
            if (isFinishing) return@evaluateJavascript
            val pageSnapshot = try {
                val jsonText = JSONTokener(encoded ?: "null").nextValue() as? String ?: return@evaluateJavascript
                org.json.JSONObject(jsonText)
            } catch (_: Exception) { org.json.JSONObject().put("state", "unknown") }
            val state = pageSnapshot.optString("state", "unknown")
            currentPageState = state
            val desktopUaConfirmed = pageSnapshot.optBoolean("desktopUa", false)
            val stateKey = "$state:${if (desktopUaConfirmed) "desktop" else "unconfirmed"}"
            // Tablet A/B: keep TikTok's native DM geometry; forcing this reflow correlated with missing incoming messages.
            if (stateKey == lastPageState) return@evaluateJavascript
            lastPageState = stateKey
            val restoreNotice = pendingRestoreNotice
            pendingRestoreNotice = null
            statusText.text = restoreNotice ?: if (!desktopUaConfirmed) {
                "WebView no confirmó el agente de escritorio. Recarga Mensajes; el sitio aún puede elegir otra interfaz."
            } else when (state) {
                "login" -> "TikTok pide iniciar sesión. Completa el acceso aquí y luego pulsa Mensajes."
                "chat_list" -> "Lista de mensajes detectada. Desplázate por los chats y abre uno para revisar stickers."
                "conversation" -> "Conversación detectada. Desplázate manualmente y escanea los stickers visibles."
                "messages_unknown" -> "Mensajes cargó, pero su estructura no se reconoce. Prueba Recargar; no se modificó la página."
                "comments" -> "Comentarios visibles en la web. Escanea para comprobar si hay imágenes marcadas como stickers."
                "other" -> "Página web cargada dentro de TikTok. Pulsa Mensajes para volver al importador de conversaciones."
                else -> "TikTok cargó una página; si el contenido no aparece, prueba Recargar o Mensajes."
            }
        }
    }

    private val PAGE_STATE_SCRIPT = """
        (() => {
          const path = location.pathname.toLowerCase();
          const has = selector => document.querySelector(selector) !== null;
          const desktopUa = /Windows NT 10\.0/.test(navigator.userAgent) && /Chrome\/120\.0\.0\.0/.test(navigator.userAgent);
          if (/\/(login|signup|register|verify|captcha)(\/|$)/.test(path) || has('input[type="password"]')) return JSON.stringify({state:'login', desktopUa});
          const messagePage = path.includes('/messages');
          if (messagePage) {
            const conversation = has('[data-e2e="chat-msg-list"], [data-e2e="chat-message"], [class*="MessageList"], [class*="Conversation"]');
            const chatList = has('[data-e2e*="chat-list"], [data-e2e*="conversation-list"], [class*="ConversationList"], [class*="ChatList"]');
            return JSON.stringify({state: conversation ? 'conversation' : chatList ? 'chat_list' : 'messages_unknown', desktopUa});
          }
          if (has('[data-e2e*="comment-list"], [data-e2e*="comment-item"], [class*="CommentList"]')) return JSON.stringify({state:'comments', desktopUa});
          return JSON.stringify({state:'other', desktopUa});
        })()
    """.trimIndent()

    /** Measured, reversible adjustment for the actual TikTok desktop DM flex row. */
    private fun adaptMessagesLayout() {
        if (!::webView.isInitialized || isFinishing) return
        webView.evaluateJavascript(MESSAGE_LAYOUT_ADAPTER_SCRIPT) { encoded ->
            if (!BuildConfig.DEBUG || isFinishing) return@evaluateJavascript
            try {
                val jsonText = JSONTokener(encoded ?: "null").nextValue() as? String ?: return@evaluateJavascript
                val result = org.json.JSONObject(jsonText)
                val action = result.optString("action")
                if (action == "applied" || action == "restored") {
                    android.util.Log.d(
                        LAYOUT_LOG_TAG,
                        "action=$action reason=${result.optString("reason")} viewport=${result.optInt("viewportWidth")} drawer=${result.optInt("drawerWidthBefore")}->${result.optInt("drawerWidthAfter")} chat=${result.optInt("chatWidthBefore")}->${result.optInt("chatWidthAfter")} listY=${result.optString("listOverflow")} ${result.optInt("listScrollHeight")}/${result.optInt("listClientHeight")} historyY=${result.optString("historyOverflow")} ${result.optInt("historyScrollHeight")}/${result.optInt("historyClientHeight")}"
                    )
                }
            } catch (_: Exception) {
                // A changed or incomplete TikTok DOM is left untouched.
            }
        }
    }

    private val MESSAGE_LAYOUT_ADAPTER_SCRIPT = """
        (() => {
          const key = '__tiktokStickerDmLayoutAdapterV1';
          if (!window[key]) {
            const saved = new Map();
            let drawerNode = null;
            let chatNode = null;
            let listMarkerNode = null;
            let historyMarkerNode = null;
            let listScrollNode = null;
            let historyScrollNode = null;
            let appliedWidth = 0;

            const write = (node, property, value) => {
              let props = saved.get(node);
              if (!props) {
                props = new Map();
                saved.set(node, props);
              }
              if (!props.has(property)) {
                props.set(property, {
                  value: node.style.getPropertyValue(property),
                  priority: node.style.getPropertyPriority(property)
                });
              }
              node.style.setProperty(property, value);
            };

            const restore = reason => {
              if (saved.size === 0) return {action:'skipped', reason};
              for (const [node, props] of saved.entries()) {
                for (const [property, original] of props.entries()) {
                  if (original.value) node.style.setProperty(property, original.value, original.priority);
                  else node.style.removeProperty(property);
                }
              }
              saved.clear();
              drawerNode = null;
              chatNode = null;
              listMarkerNode = null;
              historyMarkerNode = null;
              listScrollNode = null;
              historyScrollNode = null;
              appliedWidth = 0;
              return {action:'restored', reason};
            };

            const scrollableY = style => style.overflowY === 'auto' || style.overflowY === 'scroll';
            const findScroller = root => {
              if (!root) return null;
              return [root, ...root.querySelectorAll('*')]
                .filter(node => {
                  const style = getComputedStyle(node);
                  const rect = node.getBoundingClientRect();
                  return scrollableY(style) && node.scrollHeight > node.clientHeight + 32 &&
                    node.clientHeight >= 100 && rect.width >= 120 && rect.height >= 100;
                })
                .sort((a, b) => (b.scrollHeight - b.clientHeight) - (a.scrollHeight - a.clientHeight))[0] || null;
            };
            const topChildUnder = (node, ancestor) => {
              if (!node || !ancestor.contains(node)) return null;
              let branch = node;
              while (branch.parentElement && branch.parentElement !== ancestor) branch = branch.parentElement;
              return branch.parentElement === ancestor ? branch : null;
            };
            const apply = () => {
              if (!location.pathname.toLowerCase().includes('/messages')) return restore('route');
              if (document.querySelector('input[type="password"]')) return restore('login-form');
              if (window.innerWidth < 340) return restore('viewport-below-supported-width');

              const conversationList = document.querySelector('[data-e2e="dm-new-conversation-list"]');
              const chatbox = document.querySelector('[data-e2e="dm-new-chatbox"]');
              const history = document.querySelector('[data-e2e="dm-new-message-list"]');
              const drawerMarker = conversationList?.closest('[class*="DivMessageDrawerContainer"].egcamor6');
              const drawerBranch = drawerMarker?.closest('[class*="DivDrawerContainer"].egcamor0');
              const navPlaceholder = drawerBranch?.closest('[class*="DivSideNavPlaceholderContainer"].e1jzny4a0');
              const chatMarker = chatbox?.closest('[class*="DivFullSideNavLayout"].e18uxk845');
              const baseBody = drawerBranch?.closest('[class*="BaseBodyContainer"].e12a8nzp0');
              if (!conversationList || !chatbox || !drawerMarker || !drawerBranch || !navPlaceholder || !chatMarker || !baseBody) {
                return restore('measured-dm-chain-not-found');
              }
              const flexStyle = getComputedStyle(baseBody);
              const bodyChildren = Array.from(baseBody.children);
              const drawerTop = topChildUnder(drawerBranch, baseBody);
              const chatTop = topChildUnder(chatMarker, baseBody);
              if (flexStyle.display !== 'flex' || !['row', 'row-reverse'].includes(flexStyle.flexDirection) ||
                  bodyChildren.length !== 2 || drawerTop !== navPlaceholder || chatTop !== chatMarker ||
                  navPlaceholder.parentElement !== baseBody || chatMarker.parentElement !== baseBody || drawerTop === chatTop) {
                return restore('measured-base-body-flex-row-not-found');
              }

              // A message-history rerender is normal in TikTok. Keep the measured column
              // widths while refreshing only the scroll-node references; restoring and
              // reapplying them here can force the DM virtual list to remount its messages.
              const layoutAlreadyAdapted = drawerBranch === drawerNode && chatMarker === chatNode &&
                conversationList === listMarkerNode && saved.size > 0;
              if (saved.size > 0 && !layoutAlreadyAdapted) restore('dm-layout-roots-replaced');
              const renderedHistory = history?.querySelector('[data-e2e="dm-new-chat-item"], [data-e2e="chat-message"]');
              if (renderedHistory && !layoutAlreadyAdapted) {
                return {action:'skipped', reason:'history-mounted-avoid-width-reflow'};
              }

              const listScroller = layoutAlreadyAdapted && listScrollNode?.isConnected && conversationList.contains(listScrollNode)
                ? listScrollNode : findScroller(conversationList);
              const historyScroller = history
                ? (layoutAlreadyAdapted && history === historyMarkerNode && historyScrollNode?.isConnected && history.contains(historyScrollNode)
                    ? historyScrollNode : findScroller(history))
                : null;
              if (!listScroller || (history && !historyScroller)) return restore('inner-scroll-container-not-found');
              const listStyle = getComputedStyle(listScroller);
              const historyStyle = historyScroller ? getComputedStyle(historyScroller) : null;
              if (!scrollableY(listStyle) || (historyStyle && !scrollableY(historyStyle))) {
                return restore('inner-vertical-scroll-not-preserved');
              }

              const baseWidth = baseBody.getBoundingClientRect().width;
              const drawerBefore = drawerBranch.getBoundingClientRect().width;
              const chatBefore = chatMarker.getBoundingClientRect().width;
              const paneWidth = baseWidth - navPlaceholder.getBoundingClientRect().width;
              if (baseWidth < 340 || paneWidth < 260 || drawerBefore <= 0 || chatBefore <= 0) {
                return restore('measured-columns-not-visible');
              }
              if (!layoutAlreadyAdapted && (drawerBefore / paneWidth < 0.38 || chatBefore / paneWidth >= 0.62)) {
                return restore('columns-do-not-match-measured-problem');
              }

              const desiredWidth = Math.round(Math.max(110, Math.min(275, paneWidth * 0.345)));
              if (layoutAlreadyAdapted && desiredWidth === appliedWidth) {
                listMarkerNode = conversationList;
                historyMarkerNode = history;
                listScrollNode = listScroller;
                historyScrollNode = historyScroller;
                return {action:'unchanged', reason:'columns-stable-history-refreshed'};
              }

              const listTop = listScroller.scrollTop;
              const historyTop = historyScroller ? historyScroller.scrollTop : 0;
              drawerNode = drawerBranch;
              chatNode = chatMarker;
              listMarkerNode = conversationList;
              historyMarkerNode = history;
              listScrollNode = listScroller;
              historyScrollNode = historyScroller;
              appliedWidth = desiredWidth;
              const width = String(desiredWidth) + 'px';
              write(drawerBranch, 'width', width);
              write(drawerBranch, 'min-width', width);
              write(drawerBranch, 'max-width', width);
              write(drawerBranch, 'box-sizing', 'border-box');
              write(chatMarker, 'flex', '1 1 0%');
              write(chatMarker, 'min-width', '0');
              write(chatMarker, 'width', 'auto');

              // Width reflow must not jump either independently scrollable column.
              requestAnimationFrame(() => {
                listScroller.scrollTop = Math.min(listTop, Math.max(0, listScroller.scrollHeight - listScroller.clientHeight));
                if (historyScroller) historyScroller.scrollTop = Math.min(historyTop, Math.max(0, historyScroller.scrollHeight - historyScroller.clientHeight));
              });
              return {
                action: layoutAlreadyAdapted ? 'updated' : 'applied',
                reason: 'measured-base-body-dm-flex-row',
                viewportWidth: window.innerWidth,
                drawerWidthBefore: Math.round(drawerBefore),
                drawerWidthAfter: Math.round(drawerBranch.getBoundingClientRect().width),
                chatWidthBefore: Math.round(chatBefore),
                chatWidthAfter: Math.round(chatMarker.getBoundingClientRect().width),
                listOverflow: listStyle.overflowY,
                listScrollHeight: listScroller.scrollHeight,
                listClientHeight: listScroller.clientHeight,
                historyOverflow: historyStyle ? historyStyle.overflowY : 'not-yet-open',
                historyScrollHeight: historyScroller ? historyScroller.scrollHeight : 0,
                historyClientHeight: historyScroller ? historyScroller.clientHeight : 0
              };
            };

            window[key] = {apply};
          }
          return JSON.stringify(window[key].apply());
        })()
    """.trimIndent()

    private fun scanForStickers() {
        pendingLibraryPackStickerIds = emptyList()
        updatePrimaryImportAction(adapter.selectedUrls.size)
        statusText.text = "Escaneando el contenido visible (máximo 300 candidatos por pasada)…"
        val script = assets.open("detect_stickers.js").bufferedReader().use { it.readText() }
        webView.evaluateJavascript(script) { encodedResult ->
            try {
                val json = JSONTokener(encodedResult ?: "null").nextValue() as? String
                    ?: throw IllegalArgumentException("Respuesta inesperada")
                val array = org.json.JSONArray(json)
                val merged = LinkedHashSet(detectedUrls)
                val rejectedByHostAndReason = linkedMapOf<String, Int>()
                for (index in 0 until array.length()) {
                    val url = array.optString(index)
                    val validation = TikTokStickerUrlPolicy.validate(url)
                    if (validation.allowed) {
                        merged.add(url)
                    } else {
                        val reason = validation.reason?.id ?: "unknown"
                        val host = validation.host ?: "host-unavailable"
                        val key = "$reason $host"
                        rejectedByHostAndReason[key] = (rejectedByHostAndReason[key] ?: 0) + 1
                        if (BuildConfig.DEBUG) android.util.Log.d("TikTokImport", "candidate-rejected reason=$reason host=$host")
                    }
                }
                val rejected = rejectedByHostAndReason.values.sum()
                val rejectionSummary = rejectedByHostAndReason.entries.joinToString("; ") { (key, count) -> "$count $key" }
                val oldCount = detectedUrls.size
                detectedUrls = merged.toList()
                adapter.submitList(detectedUrls)
                panelTitle.text = "Stickers encontrados: ${detectedUrls.size}"
                btnAddToWhatsApp.isEnabled = detectedUrls.isNotEmpty()
                btnTogglePanel.text = "Resultados (${detectedUrls.size})"
                statusText.text = if (detectedUrls.isEmpty()) emptyScanMessage(rejected, rejectionSummary)
                    else "${detectedUrls.size - oldCount} nuevos · ${detectedUrls.size} acumulados. Escaneo visible: máx. 300 por pasada.${if (rejected > 0) " Rechazadas: $rejectionSummary." else ""}"
                showResults(false)
            } catch (_: Exception) {
                statusText.text = "No se pudieron leer los resultados de esta página. Prueba Recargar o vuelve a Mensajes."
            }
        }
    }

    private fun emptyScanMessage(rejected: Int, rejectionSummary: String): String {
        val message = when (currentPageState) {
        "login" -> "Primero inicia sesión en TikTok y vuelve a Mensajes."
        "chat_list" -> "No hay una conversación abierta. Abre un chat, desplázate y vuelve a escanear."
        "conversation" -> "No hay stickers aceptados entre los mensajes visibles. Desplázate a más historial y vuelve a escanear."
        "comments" -> "No se encontraron stickers marcados en los comentarios visibles. La web puede no ofrecer stickers en esta publicación."
        "messages_unknown" -> "Mensajes está abierto, pero la estructura no se reconoce; intenta Recargar o actualiza la vista."
        else -> "No se encontraron stickers marcados en el contenido visible. Abre Mensajes o comentarios y vuelve a escanear."
        }
        return if (rejected > 0) "$message Rechazadas: $rejectionSummary." else message
    }

    private fun saveSelectedToLibrary() {
        val selected = detectedUrls.filter { it in adapter.selectedUrls }
        if (selected.isEmpty()) return
        btnAddToWhatsApp.isEnabled = false
        progressBar.visibility = View.VISIBLE
        progressBar.max = selected.size
        progressBar.progress = 0
        statusText.text = "Guardando stickers seleccionados…"

        lifecycleScope.launch {
            val repository = StickerLibraryRepository(this@MainActivity)
            var saved = 0
            var duplicates = 0
            var failed = 0
            val packStickerIds = linkedSetOf<String>()
            selected.forEachIndexed { index, url ->
                val temp = File(cacheDir, "library_import_${java.util.UUID.randomUUID()}.webp")
                try {
                    val isAnimated = withContext(Dispatchers.IO) {
                        StickerProcessor.downloadOriginalSticker(url, temp)
                    }
                    when (val result = withContext(Dispatchers.IO) {
                        repository.importSticker(
                            sourceFile = temp,
                            animated = isAnimated,
                            name = "TikTok sticker",
                            source = "tiktok"
                        )
                    }) {
                        is ImportStickerResult.Saved -> {
                            saved++
                            packStickerIds.add(result.sticker.id)
                        }
                        is ImportStickerResult.Duplicate -> {
                            duplicates++
                            packStickerIds.add(result.sticker.id)
                        }
                        is ImportStickerResult.Failed -> failed++
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed++
                } finally {
                    temp.delete()
                    progressBar.progress = index + 1
                }
            }
            progressBar.visibility = View.GONE
            pendingLibraryPackStickerIds = packStickerIds.toList()
            updatePrimaryImportAction(adapter.selectedUrls.size)
            statusText.text = if (pendingLibraryPackStickerIds.isEmpty()) {
                "Guardados: $saved · duplicados: $duplicates · errores: $failed."
            } else if (pendingLibraryPackStickerIds.size < MIN_PACK_STICKERS) {
                "Guardados: $saved · duplicados: $duplicates · errores: $failed. Abre Biblioteca para añadir al menos $MIN_PACK_STICKERS y crear un paquete."
            } else {
                "Guardados: $saved · duplicados: $duplicates · errores: $failed. Siguiente: crea un paquete con estos stickers."
            }
        }
    }

    private fun updatePrimaryImportAction(selectedCount: Int) {
        val savedIds = pendingLibraryPackStickerIds
        if (savedIds.isNotEmpty()) {
            btnAddToWhatsApp.text = if (savedIds.size >= MIN_PACK_STICKERS) {
                "Preparar paquete · ${savedIds.size}"
            } else {
                "Continuar en biblioteca · ${savedIds.size}"
            }
            btnAddToWhatsApp.isEnabled = true
        } else {
            btnAddToWhatsApp.text = if (selectedCount == 0) {
                "Guardar en biblioteca"
            } else {
                "Guardar en biblioteca · $selectedCount"
            }
            btnAddToWhatsApp.isEnabled = selectedCount > 0
        }
    }

    private fun continueToPackageCreation() {
        val intent = Intent(this, LibraryActivity::class.java).apply {
            putStringArrayListExtra(LibraryActivity.EXTRA_PRESELECT_STICKER_IDS, ArrayList(pendingLibraryPackStickerIds))
            putExtra(LibraryActivity.EXTRA_GUIDED_PACKAGE_FLOW, pendingLibraryPackStickerIds.size >= MIN_PACK_STICKERS)
        }
        startActivity(intent)
    }

    companion object {
        private const val STATE_CANDIDATES = "importer.candidates"
        private const val STATE_SHOWING_RESULTS = "importer.showingResults"
        private const val MIN_PACK_STICKERS = 3
        private const val PAGE_PROBE_INTERVAL_MS = 1_800L
        private const val NAVIGATION_LOG_TAG = "TikTokNav"
        private const val LAYOUT_LOG_TAG = "TikTokLayout"
        // Known pre-regression UA. Re-evaluate only with an authenticated device comparison;
        // do not rewrite Client Hints or other headers without evidence.
        private const val DESKTOP_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    }
}
