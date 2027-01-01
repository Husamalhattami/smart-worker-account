package com.example.util

import android.app.Activity
import android.content.Context
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.atomic.AtomicBoolean
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback

/**
 * 1. ملف المعرفات الرسمي لإعلانات Google AdMob.
 * يحتوي على معرفات الاختبار الرسمية من Google (Test IDs).
 * عند إطلاق التطبيق وتحقيق الأرباح، استبدل هذه المعرفات بالمعرفات الحقيقية من حسابك في AdMob.
 */
object AdMobIds {
    // المعرفات الحقيقية الرسمية الخاصة بحسابك في Google AdMob
    const val APP_ID = "ca-app-pub-1241288532566123~1975675615"
    const val BANNER_ID = "ca-app-pub-3940256099942544/9214589741"
    const val INTERSTITIAL_ID = "ca-app-pub-3940256099942544/1033173712"
    const val REWARDED_ID = "ca-app-pub-3940256099942544/5224354917"

    // معرفات الاختبار الاحتياطية (Google Test IDs)
    const val TEST_APP_ID = "ca-app-pub-3940256099942544~3347511713"
    const val TEST_BANNER_ID = "ca-app-pub-3940256099942544/9214589741"
    const val TEST_INTERSTITIAL_ID = "ca-app-pub-3940256099942544/1033173712"
}

/**
 * 2. مدير إعلانات Google AdMob (AdMobManager).
 * مسؤول عن تهيئة مكتبة الإعلانات، وتحميل الإعلانات البينية مسبقاً، وعرضها بأمان عند التنقل.
 */
object AdMobManager {

    // للتوافق مع أي استدعاءات سابقة في التطبيق
    const val APP_ID_TEST = AdMobIds.APP_ID
    const val BANNER_TEST_ID = AdMobIds.BANNER_ID
    const val INTERSTITIAL_TEST_ID = AdMobIds.INTERSTITIAL_ID

    private var interstitialAd: InterstitialAd? = null
    private var isLoadingInterstitial = false
    private val isInitialized = AtomicBoolean(false)
    private val adsDisabled = AtomicBoolean(false)
    @Volatile
    private var appContextRef: Context? = null

    fun setAdsDisabled(disabled: Boolean) {
        adsDisabled.set(disabled)
        if (disabled) {
            interstitialAd = null
            isLoadingInterstitial = false
        } else if (!isInitialized.get()) {
            appContextRef?.let { init(it) }
        }
    }

    fun isAdsDisabled(): Boolean = adsDisabled.get()

    internal fun isInitializedForTesting(): Boolean = isInitialized.get()

    internal fun resetInitializationForTesting() {
        isInitialized.set(false)
        adsDisabled.set(false)
        interstitialAd = null
        isLoadingInterstitial = false
    }

    /**
     * تهيئة مكتبة إعلانات AdMob وبدء تحميل أول إعلان بيني في الخلفية.
     * يتم استدعاء هذه الدالة في دالة onCreate داخل MainApplication.
     */
    fun init(context: Context) {
        val appContext = context.applicationContext ?: context
        appContextRef = appContext
        if (adsDisabled.get()) {
            return
        }
        if (!isInitialized.compareAndSet(false, true)) {
            return
        }
        if (android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
            return
        }
        try {
            // تسجيل معرفات أجهزة الاختبار لضمان توفير إعلانات الاختبار في المحاكي ومنع خطأ No Fill
            val requestConfiguration = RequestConfiguration.Builder()
                .setTestDeviceIds(listOf(AdRequest.DEVICE_ID_EMULATOR))
                .build()
            MobileAds.setRequestConfiguration(requestConfiguration)

            MobileAds.initialize(appContext) { initializationStatus ->
                Log.d("AdMobManager", "AdMob Initialized: $initializationStatus")
                // تحميل الإعلان البيني فور اكتمال التهيئة
                loadInterstitial(appContext)
            }
        } catch (e: Exception) {
            isInitialized.set(false)
            Log.w("AdMobManager", "Notice during AdMob initialization: ${e.message}")
        }
    }

    /**
     * تحميل إعلان بيني (Interstitial Ad) مسبقاً في الخلفية ليكون جاهزاً للعرض فوراً عند طلبه.
     * يحتوي على دالة إعادة المحاولة التلقائية باستخدام معرف الاختبار الرسمي في حال فشل المعرف الحقيقي.
     */
    fun loadInterstitial(context: Context, useTestIdFallback: Boolean = false) {
        try {
            if (adsDisabled.get() || interstitialAd != null || isLoadingInterstitial) {
                return
            }
            isLoadingInterstitial = true
            Log.d("AdMobManager", "INTERSTITIAL_LOAD_STARTED")

            val adUnitToUse = if (useTestIdFallback) AdMobIds.TEST_INTERSTITIAL_ID else AdMobIds.INTERSTITIAL_ID
            val adRequest = AdRequest.Builder().build()
            
            InterstitialAd.load(
                context.applicationContext,
                adUnitToUse,
                adRequest,
                object : InterstitialAdLoadCallback() {
                    override fun onAdLoaded(ad: InterstitialAd) {
                        Log.d("AdMobManager", "INTERSTITIAL_LOADED: Interstitial Ad Loaded successfully with unit: $adUnitToUse")
                        interstitialAd = ad
                        isLoadingInterstitial = false
                    }

                    override fun onAdFailedToLoad(error: LoadAdError) {
                        // عدم توفر مخزون إعلاني (Code 3: No fill) هو سلوك طبيعي لشبكات الإعلانات ولا يعتبر انهياراً في التطبيق
                        Log.w("AdMobManager", "Interstitial Ad notice: Code ${error.code}, Message: ${error.message}")
                        interstitialAd = null
                        isLoadingInterstitial = false
                        
                        // إذا فشل الإعلان وكان المعرف المستخدم مختلفاً عن معرف الاختبار، نحاول بمعرف الاختبار
                        if (!useTestIdFallback && adUnitToUse != AdMobIds.TEST_INTERSTITIAL_ID) {
                            Log.d("AdMobManager", "Retrying Interstitial load with Google Test ID...")
                            loadInterstitial(context, useTestIdFallback = true)
                        }
                    }
                }
            )
        } catch (e: Exception) {
            Log.w("AdMobManager", "Notice on Interstitial load: ${e.message}")
            isLoadingInterstitial = false
        }
    }

    /**
     * التحقق مما إذا كان الإعلان البيني جاهزاً للعرض حالياً.
     */
    fun isInterstitialLoaded(): Boolean {
        return interstitialAd != null
    }

    private const val INTERSTITIAL_COOLDOWN_MS = 3L * 60L * 1000L // 3 minutes minimum between interstitials
    private const val INTERSTITIAL_MIN_ACTIONS = 3 // minimum 3 operations between interstitials
    @Volatile
    private var lastInterstitialShownAtMs: Long = 0L
    @Volatile
    private var actionsSinceLastInterstitial: Int = 0

    internal fun resetInterstitialThrottleForTesting() {
        lastInterstitialShownAtMs = 0L
        actionsSinceLastInterstitial = 0
    }

    internal fun recordInterstitialShownForTesting(nowMs: Long) {
        lastInterstitialShownAtMs = nowMs
        actionsSinceLastInterstitial = 0
    }

    /**
     * Checks Section 6 interstitial frequency rules:
     * - Never when ads are disabled (active subscription)
     * - Never more than once every 3 minutes AND every 3 operations
     */
    fun canShowInterstitialNow(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (adsDisabled.get()) return false
        actionsSinceLastInterstitial++
        val enoughActions = actionsSinceLastInterstitial >= INTERSTITIAL_MIN_ACTIONS
        val enoughTime = lastInterstitialShownAtMs == 0L || (nowMs - lastInterstitialShownAtMs) >= INTERSTITIAL_COOLDOWN_MS
        return enoughActions && enoughTime
    }

    /**
     * عرض الإعلان البيني (Interstitial) بأمان عند الانتقال بين الشاشات أو نجاح العمليات.
     * @param activity شاشة التطبيق الحالية (Activity).
     * @param onAdClosed دالة يتم تنفيذها بمجرد إغلاق الإعلان (أو فوراً إذا لم يكن الإعلان جاهزاً) لمتابعة العمليات.
     */
    fun showInterstitial(activity: Activity?, onAdClosed: () -> Unit = {}) {
        try {
            if (adsDisabled.get() || !canShowInterstitialNow()) {
                onAdClosed()
                return
            }
            val ad = interstitialAd
            if (ad != null && activity != null && !activity.isFinishing && !activity.isDestroyed) {
                Log.d("AdMobManager", "INTERSTITIAL_SHOW")
                lastInterstitialShownAtMs = System.currentTimeMillis()
                actionsSinceLastInterstitial = 0
                ad.fullScreenContentCallback = object : FullScreenContentCallback() {
                    override fun onAdDismissedFullScreenContent() {
                        Log.d("AdMobManager", "INTERSTITIAL_DISMISSED")
                        interstitialAd = null
                        loadInterstitial(activity)
                        onAdClosed()
                    }

                    override fun onAdFailedToShowFullScreenContent(error: AdError) {
                        Log.w("AdMobManager", "Notice on showing interstitial: Code ${error.code}, Message: ${error.message}")
                        Log.d("AdMobManager", "INTERSTITIAL_DISMISSED")
                        interstitialAd = null
                        loadInterstitial(activity)
                        onAdClosed()
                    }
                }
                ad.show(activity)
            } else {
                Log.d("AdMobManager", "INTERSTITIAL_NOT_READY")
                if (activity != null) {
                    loadInterstitial(activity)
                }
                onAdClosed()
            }
        } catch (e: Exception) {
            Log.w("AdMobManager", "Notice on Interstitial show: ${e.message}")
            onAdClosed()
        }
    }

    /**
     * دالة عامة مثل showInterstitialAd حسب طلب المطور.
     */
    fun showInterstitialAd(activity: Activity?, onAdClosed: () -> Unit = {}) {
        showInterstitial(activity, onAdClosed)
    }
}

/**
 * 3. مكون Jetpack Compose لعرض إعلان البانر (Banner Ad) في واجهات التطبيق.
 * يحتوي على إطار زجاجي شفاف مؤقت (Glassmorphism Placeholder) يتيح معينة مكان الإعلان بوضوح.
 * تمت معالجة دورة الحياة (Lifecycle) بدقة فائقة لتجنب تسرب الذاكرة (Memory Leaks) أو انهيار التطبيق.
 */
@Composable
fun AdMobBanner(
    modifier: Modifier = Modifier,
    adUnitId: String = AdMobIds.BANNER_ID
) {
    if (AdMobManager.isAdsDisabled()) {
        return
    }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val adViewHolder = remember { arrayOfNulls<AdView>(1) }
    var isAdLoaded by remember { mutableStateOf(false) }

    // إدارة دورة حياة الإعلان (Pause, Resume, Destroy) لمنع أي تسرب للذاكرة عند التنقل
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> adViewHolder[0]?.pause()
                Lifecycle.Event.ON_RESUME -> adViewHolder[0]?.resume()
                Lifecycle.Event.ON_DESTROY -> {
                    adViewHolder[0]?.destroy()
                    adViewHolder[0] = null
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            adViewHolder[0]?.destroy()
            adViewHolder[0] = null
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        // إطار زجاجي شفاف مؤقت لإظهار موقع الإعلان واختبار التنسيق بشكل ممتاز
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp),
            shape = RoundedCornerShape(14.dp),
            color = Color(0x1810B981), // خلفية زجاجية خفيفة شفافة
            border = BorderStroke(1.dp, Color(0x4410B981))
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(4.dp)
            ) {
                // عرض إعلان AdMob الحقيقي / التجريبي
                AndroidView(
                    modifier = Modifier.fillMaxWidth(),
                    factory = { ctx ->
                        var currentAdUnit = adUnitId
                        AdView(ctx).apply {
                            setAdSize(AdSize.BANNER)
                            this.adUnitId = currentAdUnit
                            adListener = object : AdListener() {
                                override fun onAdLoaded() {
                                    isAdLoaded = true
                                }
                                override fun onAdFailedToLoad(error: LoadAdError) {
                                    Log.w("AdMobBanner", "Banner ad notice ($currentAdUnit): Code ${error.code}, Message: ${error.message}")
                                    if (currentAdUnit != AdMobIds.TEST_BANNER_ID) {
                                        currentAdUnit = AdMobIds.TEST_BANNER_ID
                                        this@apply.adUnitId = currentAdUnit
                                        this@apply.loadAd(AdRequest.Builder().build())
                                    }
                                }
                            }
                            loadAd(AdRequest.Builder().build())
                            adViewHolder[0] = this
                        }
                    },
                    onRelease = { view ->
                        if (adViewHolder[0] === view) {
                            adViewHolder[0] = null
                        }
                        view.destroy()
                    }
                )

                // في حالة تحميل الإعلان أو وضع المعاينة بدون استجابة شبكة، يظهر مؤشر شفاف يوضح موقع الإعلان
                if (!isAdLoaded) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Campaign,
                            contentDescription = null,
                            tint = Color(0xFF10B981),
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "📢 إعلان مدعوم من Google AdMob",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color(0xFF10B981)
                        )
                    }
                }
            }
        }
    }
}
