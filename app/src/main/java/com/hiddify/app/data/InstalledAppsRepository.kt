package com.hiddify.app.data

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import com.hiddify.app.model.InstalledAppCategory
import com.hiddify.app.model.InstalledAppInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Discovers installed launcher & preset apps via privacy-friendly <queries> declarations
 * (without QUERY_ALL_PACKAGES) and determines which apps should be checked by default
 * for Per-App Split Tunneling (Telegram, Instagram, WhatsApp, WhatsApp Business,
 * Chrome, YouTube, YouTube Kids, TikTok, PUBG & installed games).
 */
class InstalledAppsRepository(private val context: Context) {

    suspend fun loadInstalledApps(): List<InstalledAppInfo> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val selfPkg = context.packageName
        val discovered = LinkedHashMap<String, ApplicationInfo>()

        // 1. Discover all launchable apps visible via <queries> MAIN/LAUNCHER intent
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(launcherIntent, 0)
            }
        }.getOrDefault(emptyList())

        for (ri in resolved) {
            val appInfo = ri.activityInfo?.applicationInfo ?: continue
            if (appInfo.packageName != selfPkg) {
                discovered[appInfo.packageName] = appInfo
            }
        }

        // 2. Also explicitly probe known preset packages declared in <queries>
        for (pkg in ALL_DEFAULT_VPN_PACKAGES) {
            if (pkg == selfPkg || discovered.containsKey(pkg)) continue
            val appInfo = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getApplicationInfo(pkg, 0)
                }
            }.getOrNull()
            if (appInfo != null) {
                discovered[pkg] = appInfo
            }
        }

        discovered.values
            .map { info ->
                val pkg = info.packageName
                val label = runCatching { pm.getApplicationLabel(info)?.toString() }.getOrNull()
                    ?.takeIf { it.isNotBlank() } ?: pkg
                val isGame = isGamePackage(info)
                val category = classifyCategory(pkg, isGame)
                val isRecommended = isRecommendedDefault(pkg, isGame)
                val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                    (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0

                InstalledAppInfo(
                    packageName = pkg,
                    label = label,
                    category = category,
                    isRecommendedDefault = isRecommended,
                    isSystemApp = isSystem,
                )
            }
            .sortedWith(
                compareByDescending<InstalledAppInfo> { it.isRecommendedDefault }
                    .thenBy { it.category.sortOrder }
                    .thenBy { it.label.lowercase() }
            )
    }

    suspend fun loadAppIconBitmap(packageName: String, sizePx: Int = 96): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val drawable = context.packageManager.getApplicationIcon(packageName)
            drawableToBitmap(drawable, sizePx)
        }.getOrNull()
    }

    private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            val bmp = drawable.bitmap
            if (bmp.width <= sizePx && bmp.height <= sizePx) return bmp
            return Bitmap.createScaledBitmap(bmp, sizePx, sizePx, true)
        }
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bitmap
    }

    private fun isGamePackage(info: ApplicationInfo): Boolean {
        if (info.packageName in DEFAULT_GAME_PACKAGES) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && info.category == ApplicationInfo.CATEGORY_GAME) {
            return true
        }
        @Suppress("DEPRECATION")
        if ((info.flags and ApplicationInfo.FLAG_IS_GAME) != 0) {
            return true
        }
        return false
    }

    private fun classifyCategory(pkg: String, isGame: Boolean): InstalledAppCategory = when {
        isGame -> InstalledAppCategory.GAMES
        pkg in DEFAULT_SOCIAL_PACKAGES -> InstalledAppCategory.SOCIAL
        pkg in DEFAULT_VIDEO_PACKAGES -> InstalledAppCategory.VIDEO
        pkg in DEFAULT_BROWSER_PACKAGES -> InstalledAppCategory.BROWSERS
        else -> InstalledAppCategory.OTHER
    }

    private fun isRecommendedDefault(pkg: String, isGame: Boolean): Boolean {
        return isGame || pkg in ALL_DEFAULT_VPN_PACKAGES
    }

    companion object {
        val DEFAULT_SOCIAL_PACKAGES = setOf(
            "org.telegram.messenger",
            "org.telegram.messenger.web",
            "org.thunderdog.challegram",
            "org.telegram.plus",
            "com.instagram.android",
            "com.instagram.lite",
            "com.whatsapp",
            "com.whatsapp.w4b",
            "com.twitter.android",
            "com.discord",
        )

        val DEFAULT_VIDEO_PACKAGES = setOf(
            "com.google.android.youtube",
            "com.google.android.apps.youtube.kids",
            "com.google.android.apps.youtube.music",
            "com.zhiliaoapp.musically",
            "com.ss.android.ugc.trill",
            "com.zhiliaoapp.musically.go",
        )

        val DEFAULT_BROWSER_PACKAGES = setOf(
            "com.android.chrome",
            "com.chrome.beta",
            "com.chrome.dev",
            "org.mozilla.firefox",
            "com.brave.browser",
        )

        val DEFAULT_GAME_PACKAGES = setOf(
            "com.tencent.ig",                   // PUBG Mobile Global
            "com.pubg.krmobile",                // PUBG Mobile KR
            "com.rekoo.pubgm",                  // PUBG Mobile TW
            "com.vng.pubgmobile",               // PUBG Mobile VN
            "com.pubg.newstate",                // PUBG: New State
            "com.pubg.imobile",                 // BGMI
            "com.activision.callofduty.shooter",// Call of Duty Mobile
            "com.dts.freefireth",               // Free Fire
            "com.dts.freefiremax",              // Free Fire MAX
            "com.supercell.clashofclans",       // Clash of Clans
            "com.supercell.clashroyale",        // Clash Royale
            "com.supercell.brawlstars",         // Brawl Stars
            "com.roblox.client",                // Roblox
            "com.mobile.legends",               // Mobile Legends
            "com.miHoYo.GenshinImpact",         // Genshin Impact
            "com.ea.gp.fifamobile",             // EA Sports FC Mobile
        )

        val ALL_DEFAULT_VPN_PACKAGES: Set<String> =
            DEFAULT_SOCIAL_PACKAGES + DEFAULT_VIDEO_PACKAGES + DEFAULT_BROWSER_PACKAGES + DEFAULT_GAME_PACKAGES
    }
}
