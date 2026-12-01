package id.replyforge.agent;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;

import org.json.JSONObject;

/**
 * Honest real-time channel & OS permission detector for ReplyForge.
 * Strictly detects WhatsApp Business (com.whatsapp.w4b) ONLY. Personal WhatsApp is never inspected.
 */
public final class ChannelConnectionDetector {

    public static final String PKG_WA_BUSINESS = "com.whatsapp.w4b";
    public static final String[] SHOPEE_PACKAGES = {
            "com.shopee.shopeeseller",
            "com.shopee.id",
            "com.shopee.seller"
    };

    public enum ChannelState {
        DISABLED_BY_USER,
        NOT_INSTALLED,
        PERMISSION_OFF,
        WAITING_SIGNAL,
        CONNECTED_ACTIVE
    }

    public static class ChannelStatus {
        public final ChannelState state;
        public final String shortLabel;
        public final String detail;
        public final String installedPackage;
        public final long lastSignalAt;

        public ChannelStatus(ChannelState state, String shortLabel, String detail,
                             String installedPackage, long lastSignalAt) {
            this.state = state;
            this.shortLabel = shortLabel;
            this.detail = detail;
            this.installedPackage = installedPackage;
            this.lastSignalAt = lastSignalAt;
        }
    }

    public enum OverallLevel {
        ERROR,
        WAITING,
        READY
    }

    public static class OverallStatus {
        public final OverallLevel level;
        public final String headerPillText;
        public final String bannerTitle;
        public final String bannerDesc;
        public final boolean showBanner;

        public OverallStatus(OverallLevel level, String headerPillText,
                             String bannerTitle, String bannerDesc, boolean showBanner) {
            this.level = level;
            this.headerPillText = headerPillText;
            this.bannerTitle = bannerTitle;
            this.bannerDesc = bannerDesc;
            this.showBanner = showBanner;
        }
    }

    private ChannelConnectionDetector() {}

    public static boolean isNotificationListenerEnabled(Context context) {
        if (context == null) return false;
        String flat = Settings.Secure.getString(
                context.getContentResolver(), "enabled_notification_listeners");
        if (TextUtils.isEmpty(flat)) return false;
        String[] names = flat.split(":");
        for (String name : names) {
            ComponentName cn = ComponentName.unflattenFromString(name);
            if (cn != null && TextUtils.equals(context.getPackageName(), cn.getPackageName())) {
                return true;
            }
        }
        return false;
    }

    public static boolean isPostNotificationsGranted(Context context) {
        if (context == null) return false;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true;
        return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean isBatteryOptimizationIgnored(Context context) {
        if (context == null) return false;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(context.getPackageName());
    }

    public static boolean isPackageInstalled(Context context, String pkg) {
        if (context == null || TextUtils.isEmpty(pkg)) return false;
        try {
            PackageManager pm = context.getPackageManager();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0));
            } else {
                pm.getPackageInfo(pkg, 0);
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean isWhatsAppBusinessInstalled(Context context) {
        return isPackageInstalled(context, PKG_WA_BUSINESS);
    }

    public static String findInstalledShopeePackage(Context context) {
        for (String pkg : SHOPEE_PACKAGES) {
            if (isPackageInstalled(context, pkg)) {
                return pkg;
            }
        }
        return null;
    }

    public static boolean launchPackage(Context context, String pkg) {
        if (context == null || TextUtils.isEmpty(pkg)) return false;
        try {
            Intent launch = context.getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(launch);
                return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    public static ChannelStatus getWhatsAppStatus(Context context, ReplyForgeDb db) {
        JSONObject settings = db != null ? db.getSettings() : new JSONObject();
        boolean enabled = !"0".equals(settings.optString("use_whatsapp", "1"));
        if (!enabled) {
            return new ChannelStatus(
                    ChannelState.DISABLED_BY_USER,
                    "Nonaktif",
                    "Kanal WhatsApp Business dimatikan di Pengaturan Toko.",
                    null, 0L);
        }

        boolean installed = isWhatsAppBusinessInstalled(context);
        if (!installed) {
            return new ChannelStatus(
                    ChannelState.NOT_INSTALLED,
                    "Belum Terpasang",
                    "Aplikasi WhatsApp Business belum terpasang di HP ini. ReplyForge tidak membaca WhatsApp pribadi.",
                    null, 0L);
        }

        if (!isNotificationListenerEnabled(context)) {
            return new ChannelStatus(
                    ChannelState.PERMISSION_OFF,
                    "Izin Mati",
                    "WhatsApp Business ditemukan, tapi Izin Akses Notifikasi OS belum dinyalakan.",
                    PKG_WA_BUSINESS, 0L);
        }

        long lastSignal = parseLongSafe(settings.optString("wa_last_signal_at", "0"));
        if (lastSignal <= 0L) {
            return new ChannelStatus(
                    ChannelState.WAITING_SIGNAL,
                    "Menunggu Chat",
                    "Aplikasi terdeteksi & izin aktif, tapi belum ada chat masuk. Pastikan akun WA Business sudah login dan notifikasi chat menyala.",
                    PKG_WA_BUSINESS, 0L);
        }

        return new ChannelStatus(
                ChannelState.CONNECTED_ACTIVE,
                "Terhubung",
                "Terhubung aktif · Sinyal terakhir " + formatRelativeTime(lastSignal) + ".",
                PKG_WA_BUSINESS, lastSignal);
    }

    public static ChannelStatus getShopeeStatus(Context context, ReplyForgeDb db) {
        JSONObject settings = db != null ? db.getSettings() : new JSONObject();
        boolean enabled = !"0".equals(settings.optString("use_shopee", "1"));
        if (!enabled) {
            return new ChannelStatus(
                    ChannelState.DISABLED_BY_USER,
                    "Nonaktif",
                    "Kanal Shopee Seller dimatikan di Pengaturan Toko.",
                    null, 0L);
        }

        String shopeePkg = findInstalledShopeePackage(context);
        if (shopeePkg == null) {
            return new ChannelStatus(
                    ChannelState.NOT_INSTALLED,
                    "Belum Terpasang",
                    "Aplikasi Shopee / Shopee Seller belum terpasang di HP ini. Pasang lalu login akun toko Anda terlebih dahulu.",
                    null, 0L);
        }

        if (!isNotificationListenerEnabled(context)) {
            return new ChannelStatus(
                    ChannelState.PERMISSION_OFF,
                    "Izin Mati",
                    "Aplikasi Shopee ditemukan, tapi Izin Akses Notifikasi OS belum dinyalakan.",
                    shopeePkg, 0L);
        }

        long lastSignal = parseLongSafe(settings.optString("shopee_last_signal_at", "0"));
        if (lastSignal <= 0L) {
            return new ChannelStatus(
                    ChannelState.WAITING_SIGNAL,
                    "Cek Login Akun",
                    "Aplikasi terdeteksi, namun belum ada notifikasi akun Shopee masuk. Pastikan akun toko sudah LOGIN di Shopee Seller dan notifikasi chat aktif.",
                    shopeePkg, 0L);
        }

        return new ChannelStatus(
                ChannelState.CONNECTED_ACTIVE,
                "Terhubung",
                "Terhubung aktif · Sinyal terakhir " + formatRelativeTime(lastSignal) + ".",
                shopeePkg, lastSignal);
    }

    public static OverallStatus getOverallStatus(Context context, ReplyForgeDb db) {
        boolean listenerOn = isNotificationListenerEnabled(context);
        boolean postNotifOn = isPostNotificationsGranted(context);
        ChannelStatus wa = getWhatsAppStatus(context, db);
        ChannelStatus shopee = getShopeeStatus(context, db);

        if (!listenerOn) {
            return new OverallStatus(
                    OverallLevel.ERROR,
                    "Izin Mati",
                    "Akses Notifikasi OS Belum Aktif",
                    "Asisten belum bisa membaca chat WA Business maupun Shopee. Ketuk di sini untuk mengaktifkan.",
                    true);
        }

        if (!postNotifOn) {
            return new OverallStatus(
                    OverallLevel.ERROR,
                    "Perlu Izin",
                    "Izin Notifikasi Android Belum Aktif",
                    "Aktifkan izin notifikasi agar layanan latar belakang & draf balasan Shopee bisa muncul.",
                    true);
        }

        boolean waMissing = wa.state == ChannelState.NOT_INSTALLED;
        boolean shopeeMissing = shopee.state == ChannelState.NOT_INSTALLED;
        if (waMissing && shopeeMissing) {
            return new OverallStatus(
                    OverallLevel.ERROR,
                    "Kanal Kosong",
                    "WA Business & Shopee Belum Terpasang",
                    "Pasang WhatsApp Business atau Shopee Seller di HP ini agar asisten bisa mulai bekerja.",
                    true);
        }

        if (waMissing || shopeeMissing) {
            String missingName = waMissing ? "WhatsApp Business" : "Shopee Seller";
            return new OverallStatus(
                    OverallLevel.WAITING,
                    "Sebagian Siap",
                    missingName + " Belum Terpasang",
                    "Ketuk untuk cek koneksi atau matikan " + missingName + " jika toko Anda tidak memakainya.",
                    true);
        }

        boolean waWaiting = wa.state == ChannelState.WAITING_SIGNAL;
        boolean shopeeWaiting = shopee.state == ChannelState.WAITING_SIGNAL;
        if (waWaiting && shopeeWaiting) {
            return new OverallStatus(
                    OverallLevel.WAITING,
                    "Menunggu Sinyal",
                    "Pastikan Akun WA Business & Shopee Sudah Login",
                    "Izin OS sudah aktif, tapi belum ada sinyal notifikasi masuk. Ketuk untuk cek panduan koneksi.",
                    true);
        }

        if (shopeeWaiting) {
            return new OverallStatus(
                    OverallLevel.WAITING,
                    "Menunggu Chat",
                    "Shopee Seller Menunggu Chat Masuk",
                    "Aplikasi Shopee terpasang & izin aktif, tapi belum ada chat masuk. Pastikan akun toko sudah login dan notifikasi chat menyala.",
                    true);
        }

        if (waWaiting) {
            return new OverallStatus(
                    OverallLevel.WAITING,
                    "Cek WA Biz",
                    "WhatsApp Business Belum Menerima Sinyal Chat",
                    "Pastikan akun sudah login di WhatsApp Business (bukan WA biasa) dan notifikasi chat menyala.",
                    true);
        }

        if (wa.state == ChannelState.DISABLED_BY_USER && shopee.state == ChannelState.DISABLED_BY_USER) {
            return new OverallStatus(
                    OverallLevel.WAITING,
                    "Dijeda",
                    "Semua Kanal Sedang Dimatikan",
                    "Nyalakan minimal satu kanal di tab Toko agar asisten dapat memantau chat pembeli.",
                    true);
        }

        return new OverallStatus(
                OverallLevel.READY,
                "Aktif",
                "Semua Kanal Terhubung Aktif",
                "WhatsApp Business & Shopee Seller berjalan normal.",
                false);
    }

    public static String formatRelativeTime(long timestampMs) {
        if (timestampMs <= 0L) return "belum pernah";
        long diff = Math.max(0L, System.currentTimeMillis() - timestampMs);
        long minutes = diff / 60_000L;
        if (minutes < 1L) return "baru saja";
        if (minutes < 60L) return minutes + " menit lalu";
        long hours = minutes / 60L;
        if (hours < 24L) return hours + " jam lalu";
        long days = hours / 24L;
        return days + " hari lalu";
    }

    private static long parseLongSafe(String raw) {
        if (TextUtils.isEmpty(raw)) return 0L;
        try {
            return Long.parseLong(raw.trim());
        } catch (Exception e) {
            return 0L;
        }
    }
}
