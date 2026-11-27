package com.example.bodycode

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity

import java.io.BufferedInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var web: WebView

    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var pendingWebPermission: PermissionRequest? = null

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private var isFullScreen = false

    private lateinit var imageCacheDir: File

    private val imageCacheLock = Any()

    companion object {

        private const val FILE_CHOOSER_REQUEST_CODE = 1001
        private const val AUDIO_PERMISSION_REQUEST_CODE = 1002

        private const val SERVER_HOST = "188.40.198.230"
        private const val SERVER_PORT = 5000

        private const val FLASK_ORIGIN =
            "http://$SERVER_HOST:$SERVER_PORT"

        // مدت اعتبار کش تصاویر: ۷ روز
        private const val IMAGE_CACHE_TTL_MS =
            7L * 24L * 60L * 60L * 1000L

        // حداکثر حجم کش: ۲۰۰ مگابایت
        private const val IMAGE_CACHE_MAX_BYTES =
            200L * 1024L * 1024L

        private val IMAGE_EXTENSIONS = setOf(
            "jpg", "jpeg", "png", "webp", "gif",
            "bmp", "svg", "avif", "ico"
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // پوشه اختصاصی کش تصاویر
        imageCacheDir = File(cacheDir, "image_cache")
        if (!imageCacheDir.exists()) {
            imageCacheDir.mkdirs()
        }

        // پاکسازی پس‌زمینه‌ای کش
        cleanupCacheAsync()

        val rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(7, 17, 30))
        }

        val header = TextView(this).apply {
            text = "بادی کد و ایموشن کد دقیق"
            textSize = 20f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setBackgroundColor(Color.rgb(13, 27, 44))
            setPadding(0, 30, 0, 30)
        }

        rootLayout.addView(header, LinearLayout.LayoutParams(-1, -2))

        web = WebView(this).apply {

            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = true

            // کش معمولی WebView غیرفعال است؛ کش تصاویر دستی مدیریت می‌شود
            settings.cacheMode =
                android.webkit.WebSettings.LOAD_NO_CACHE

            settings.mediaPlaybackRequiresUserGesture = false

            settings.allowFileAccess = true
            settings.allowContentAccess = true

            // پنجره‌های جدید
            settings.javaScriptCanOpenWindowsAutomatically = true
            settings.setSupportMultipleWindows(true)

            setBackgroundColor(Color.WHITE)
        }

        web.webViewClient = object : WebViewClient() {

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {

                if (request == null) return null

                try {
                    if (request.method != "GET") return null
                    if (request.isForMainFrame) return null

                    val uri = request.url
                    if (uri.scheme != "http" || uri.host != SERVER_HOST) {
                        return null
                    }

                    if (!isImageRequest(request)) return null

                    return loadCachedImage(request)

                } catch (_: Exception) {
                    return null
                }
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {

                val url = request?.url ?: return false

                // صفحات داخلی سرور در WebView باز شوند
                if (
                    url.scheme == "http" &&
                    url.host == SERVER_HOST &&
                    url.port == SERVER_PORT
                ) {
                    return false
                }

                if (url.scheme == "http" || url.scheme == "https") {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, url))
                    } catch (_: Exception) {
                        return false
                    }
                    return true
                }

                return false
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame != true) return

                val errorMsg = error?.description?.toString() ?: "نامشخص"
                val html = """
                    <!DOCTYPE html>
                    <html dir="rtl">
                    <head><meta charset="UTF-8"></head>
                    <body style="background:#07111E;color:white;text-align:center;
                                 padding-top:50px;font-family:sans-serif;">
                        <h2>خطا در اتصال به سرور</h2>
                        <p>کد خطا: $errorMsg</p>
                        <p>آدرس: $FLASK_ORIGIN</p>
                    </body>
                    </html>
                """.trimIndent()

                view?.loadDataWithBaseURL(
                    FLASK_ORIGIN, html, "text/html", "UTF-8", null
                )
            }
        }

        web.webChromeClient = object : WebChromeClient() {

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {

                fileChooserCallback?.onReceiveValue(null)
                fileChooserCallback = filePathCallback

                if (filePathCallback == null || fileChooserParams == null) {
                    fileChooserCallback = null
                    return false
                }

                return try {
                    val intent = fileChooserParams.createIntent()
                    startActivityForResult(intent, FILE_CHOOSER_REQUEST_CODE)
                    true
                } catch (_: ActivityNotFoundException) {
                    fileChooserCallback?.onReceiveValue(null)
                    fileChooserCallback = null
                    true
                } catch (_: Exception) {
                    fileChooserCallback?.onReceiveValue(null)
                    fileChooserCallback = null
                    true
                }
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {

                    val origin = request.origin

                    val trustedOrigin =
                        origin.scheme == "http" &&
                        origin.host == SERVER_HOST &&
                        origin.port == SERVER_PORT

                    if (!trustedOrigin) {
                        request.deny()
                        return@runOnUiThread
                    }

                    val audioResources = request.resources.filter {
                        it == PermissionRequest.RESOURCE_AUDIO_CAPTURE
                    }

                    if (audioResources.isEmpty()) {
                        request.deny()
                        return@runOnUiThread
                    }

                    if (hasAudioPermission()) {
                        request.grant(audioResources.toTypedArray())
                    } else {
                        pendingWebPermission?.deny()
                        pendingWebPermission = request

                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            requestPermissions(
                                arrayOf(Manifest.permission.RECORD_AUDIO),
                                AUDIO_PERMISSION_REQUEST_CODE
                            )
                        }
                    }
                }
            }

            override fun onPermissionRequestCanceled(request: PermissionRequest) {
                if (pendingWebPermission === request) {
                    pendingWebPermission = null
                }
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {

                // باز کردن پنجره جدید در همان WebView
                val tempWebView = WebView(this@MainActivity)
                tempWebView.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        v: WebView?,
                        req: WebResourceRequest?
                    ): Boolean {
                        val u = req?.url ?: return false
                        if (u.scheme == "http" && u.host == SERVER_HOST) {
                            web.loadUrl(u.toString())
                        } else {
                            try {
                                startActivity(Intent(Intent.ACTION_VIEW, u))
                            } catch (_: Exception) { }
                        }
                        tempWebView.destroy()
                        return true
                    }
                }

                val transport = resultMsg?.obj as? WebView.WebViewTransport
                transport?.webView = tempWebView
                resultMsg?.sendToTarget()
                return true
            }

            override fun onShowCustomView(
                view: View?,
                callback: CustomViewCallback?
            ) {

                if (view == null || callback == null) return

                if (customView != null) {
                    callback.onCustomViewHidden()
                    return
                }

                customView = view
                customViewCallback = callback
                isFullScreen = true

                web.visibility = View.GONE

                window.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                )

                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

                val decor = window.decorView as FrameLayout
                decor.addView(
                    view,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
            }

            override fun onHideCustomView() {
                hideCustomView()
            }
        }

        rootLayout.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))

        setContentView(rootLayout)

        // مدیریت مدرن دکمه بازگشت
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    when {
                        isFullScreen -> hideCustomView()
                        ::web.isInitialized && web.canGoBack() -> web.goBack()
                        else -> {
                            isEnabled = false
                            onBackPressedDispatcher.onBackPressed()
                        }
                    }
                }
            }
        )

        web.loadUrl(FLASK_ORIGIN)
    }

    // بررسی مجوز میکروفون، سازگار با نسخه‌های قدیمی
    private fun hasAudioPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    // تشخیص درخواست تصویر
    private fun isImageRequest(request: WebResourceRequest): Boolean {

        val path = request.url.path ?: ""
        val extension = path
            .substringAfterLast(".", "")
            .toLowerCase(Locale.US)

        if (extension in IMAGE_EXTENSIONS) return true

        val accept = request.requestHeaders.entries
            .firstOrNull { it.key.equals("Accept", ignoreCase = true) }
            ?.value ?: ""

        return accept.contains("image/", ignoreCase = true)
    }

    // تولید شناسه امن برای هر تصویر
    private fun createImageCacheKey(
        url: String,
        cookie: String,
        authorization: String
    ): String {
        val source = "$url|$cookie|$authorization"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(source.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    // خواندن هدر درخواست بدون حساسیت به حروف
    private fun getRequestHeader(
        request: WebResourceRequest,
        name: String
    ): String? {
        return request.requestHeaders.entries
            .firstOrNull { it.key.equals(name, ignoreCase = true) }
            ?.value
    }

    // بارگذاری تصویر از کش یا سرور (بدون بافر کامل در RAM)
    private fun loadCachedImage(
        request: WebResourceRequest
    ): WebResourceResponse? {

        val url = request.url.toString()

        val cookie = CookieManager.getInstance().getCookie(url) ?: ""
        val authorization = getRequestHeader(request, "Authorization") ?: ""

        val cacheKey = createImageCacheKey(url, cookie, authorization)

        val imageFile = File(imageCacheDir, "$cacheKey.img")
        val metaFile = File(imageCacheDir, "$cacheKey.meta")

        // ۱) کش معتبر
        synchronized(imageCacheLock) {
            if (imageFile.exists() && metaFile.exists()) {

                val age = System.currentTimeMillis() - imageFile.lastModified()

                if (age in 0..IMAGE_CACHE_TTL_MS) {

                    val mimeType = metaFile.readText().trim()

                    if (mimeType.startsWith("image/")) {
                        return WebResourceResponse(
                            mimeType,
                            null,
                            200,
                            "OK",
                            emptyMap(),
                            BufferedInputStream(imageFile.inputStream())
                        )
                    }
                }
            }
        }

        // ۲) دریافت از شبکه و ذخیره مستقیم روی دیسک
        var connection: HttpURLConnection? = null
        val tempImage = File(imageCacheDir, "$cacheKey.tmp")
        val tempMeta = File(imageCacheDir, "$cacheKey.meta.tmp")

        try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12000
                readTimeout = 20000
                instanceFollowRedirects = true

                listOf("User-Agent", "Accept", "Referer", "Authorization")
                    .forEach { headerName ->
                        getRequestHeader(request, headerName)
                            ?.takeIf { it.isNotBlank() }
                            ?.let { setRequestProperty(headerName, it) }
                    }

                if (cookie.isNotBlank()) {
                    setRequestProperty("Cookie", cookie)
                }

                setRequestProperty("Accept-Encoding", "identity")
            }

            connection.connect()

            if (connection.responseCode !in 200..299) return null

            val contentType = connection.contentType
                ?.substringBefore(";")
                ?.trim()
                ?.toLowerCase(Locale.US)
                ?: return null

            if (!contentType.startsWith("image/")) return null

            // استریم مستقیم به فایل، بدون readBytes
            connection.inputStream.use { input ->
                tempImage.outputStream().use { output ->
                    input.copyTo(output)
                }
            }

            if (tempImage.length() == 0L) {
                tempImage.delete()
                return null
            }

            // ذخیره اتمیک در کش
            synchronized(imageCacheLock) {

                if (imageFile.exists()) imageFile.delete()
                if (metaFile.exists()) metaFile.delete()

                if (!tempImage.renameTo(imageFile)) {
                    tempImage.delete()
                    return null
                }

                tempMeta.writeText(contentType)

                if (!tempMeta.renameTo(metaFile)) {
                    imageFile.delete()
                    return null
                }

                imageFile.setLastModified(System.currentTimeMillis())
            }

            return WebResourceResponse(
                contentType,
                null,
                200,
                "OK",
                emptyMap(),
                BufferedInputStream(imageFile.inputStream())
            )

        } catch (_: Exception) {
            tempImage.delete()
            tempMeta.delete()
            return null
        } finally {
            connection?.disconnect()
        }
    }

    // پاکسازی پس‌زمینه‌ای کش
    private fun cleanupCacheAsync() {
        Thread {
            try {
                val now = System.currentTimeMillis()

                imageCacheDir.listFiles()?.forEach { file ->
                    if (now - file.lastModified() > IMAGE_CACHE_TTL_MS) {
                        file.delete()
                    }
                }

                // اگر مجموع حجم > سقف، قدیمی‌ترین‌ها حذف شوند
                val files = imageCacheDir.listFiles()
                    ?.sortedBy { it.lastModified() }
                    ?: return@Thread

                var total = files.sumOf { it.length() }

                for (file in files) {
                    if (total <= IMAGE_CACHE_MAX_BYTES) break
                    total -= file.length()
                    file.delete()
                }
            } catch (_: Exception) { }
        }.start()
    }

    private fun hideCustomView() {

        if (!isFullScreen) return

        val decor = window.decorView as FrameLayout

        customView?.let { decor.removeView(it) }
        customView = null

        val callback = customViewCallback
        customViewCallback = null

        isFullScreen = false

        web.visibility = View.VISIBLE

        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        callback?.onCustomViewHidden()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode == FILE_CHOOSER_REQUEST_CODE) {

            val callback = fileChooserCallback
            fileChooserCallback = null

            if (callback != null) {
                val results =
                    if (resultCode == Activity.RESULT_OK) {
                        WebChromeClient.FileChooserParams.parseResult(
                            resultCode, data
                        )
                    } else null

                callback.onReceiveValue(results)
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(
            requestCode, permissions, grantResults
        )

        if (requestCode == AUDIO_PERMISSION_REQUEST_CODE) {

            val request = pendingWebPermission
            pendingWebPermission = null

            if (request != null) {

                val granted = grantResults.isNotEmpty() &&
                    grantResults[0] == PackageManager.PERMISSION_GRANTED

                if (granted && hasAudioPermission()) {
                    request.grant(
                        arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                    )
                } else {
                    request.deny()
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        if (::web.isInitialized) {
            web.onPause()
            web.pauseTimers()
        }
    }

    override fun onResume() {
        super.onResume()
        if (::web.isInitialized) {
            web.resumeTimers()
            web.onResume()
        }
    }

    override fun onDestroy() {
        try {
            fileChooserCallback?.onReceiveValue(null)
        } catch (_: Exception) { }
        fileChooserCallback = null

        try {
            pendingWebPermission?.deny()
        } catch (_: Exception) { }
        pendingWebPermission = null

        if (isFullScreen) hideCustomView()

        if (::web.isInitialized) {
            web.destroy()
        }

        super.onDestroy()
    }
}
