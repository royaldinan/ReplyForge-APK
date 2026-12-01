package id.replyforge.agent;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import androidx.core.app.NotificationCompat;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * On-Device Android Notification Interceptor & Autonomous AI Agent.
 * - Strictly isolates WhatsApp Business (com.whatsapp.w4b) and blocks personal WhatsApp (com.whatsapp).
 * - Records genuine live channel signals for honest connection status detection.
 * - Unpacks Shopee grouped notifications and runs Smart Copilot draft generation per buyer.
 */
public class ReplyForgeNotificationService extends NotificationListenerService {

    private static final String TAG = "ReplyForgeAgent";
    private static final String CHANNEL_ID = "replyforge_agent_status";
    private static final String ALERT_CHANNEL_ID = "replyforge_anomaly_alerts";

    private static final String PRIVATE_WHATSAPP_PACKAGE = "com.whatsapp";

    private static final Set<String> PACKAGE_WHITELIST = new HashSet<>(Arrays.asList(
            "com.whatsapp.w4b",
            "com.shopee.id",
            "com.shopee.shopeeseller",
            "com.shopee.seller"
    ));

    private static final Pattern SELLER_APP_TITLE = Pattern.compile("^shopee\\s+seller.*");
    private static final Pattern OTP_KEYWORD_PATTERN = Pattern.compile(
            "\\b(otp|pin|cvv|kode\\s+verifikasi|kode\\s+rahasia|verification\\s+code|security\\s+code|kode\\s+masuk)\\b");
    private static final Pattern OTP_DIGITS_PATTERN = Pattern.compile("\\b\\d{4,8}\\b");

    private static final Map<String, Notification.Action> cachedActionsByThread = new ConcurrentHashMap<>();
    private static final Map<String, String> lastRepliedTextByThread = new ConcurrentHashMap<>();
    private static final Map<String, PendingIntent> cachedContentIntentsByThread = new ConcurrentHashMap<>();
    private static volatile ReplyForgeNotificationService activeInstance;

    public static PendingIntent getContentIntentForThread(String threadId) {
        return threadId != null ? cachedContentIntentsByThread.get(threadId.toLowerCase(Locale.ROOT).trim()) : null;
    }

    private final ExecutorService executor = Executors.newFixedThreadPool(4);
    private ReplyForgeDb db;

    public static class StyleMessage {
        public final String sender;
        public final String text;

        public StyleMessage(String sender, String text) {
            this.sender = sender;
            this.text = text;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        activeInstance = this;
        db = ReplyForgeDb.getInstance(this);
        ensureNotificationChannels();
    }

    @Override
    public void onDestroy() {
        activeInstance = null;
        executor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        activeInstance = this;
        ensureNotificationChannels();
        Log.i(TAG, "NotificationListener connected.");
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        Log.w(TAG, "NotificationListener disconnected.");
    }

    private void ensureNotificationChannels() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel chan = new NotificationChannel(
                    CHANNEL_ID, "Status Agen ReplyForge", NotificationManager.IMPORTANCE_LOW);
            chan.setDescription("Menjaga pemantauan chat toko tetap aktif di latar belakang.");
            nm.createNotificationChannel(chan);

            NotificationChannel alertChan = new NotificationChannel(
                    ALERT_CHANNEL_ID, "Draf & Peringatan ReplyForge", NotificationManager.IMPORTANCE_HIGH);
            alertChan.setDescription("Notifikasi draf balasan Shopee dan peringatan keamanan penjual.");
            alertChan.enableVibration(true);
            nm.createNotificationChannel(alertChan);
        }
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) return;
        String pkg = sbn.getPackageName();

        if (PRIVATE_WHATSAPP_PACKAGE.equals(pkg)) {
            return;
        }
        if (pkg == null || !PACKAGE_WHITELIST.contains(pkg)) {
            return;
        }

        Notification notification = sbn.getNotification();
        if (notification == null) return;

        ReplyForgeDb database = database();
        if (database == null) return;

        boolean isWhatsApp = "com.whatsapp.w4b".equals(pkg);
        String channel = isWhatsApp ? "whatsapp" : "shopee";

        JSONObject settings = database.getSettings();
        if (isWhatsApp && "0".equals(settings.optString("use_whatsapp", "1"))) return;
        if (!isWhatsApp && "0".equals(settings.optString("use_shopee", "1"))) return;

        Bundle extras = notification.extras != null ? notification.extras : new Bundle();
        boolean isGroupSummary = (notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0;
        boolean isGroupConversation = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false);

        if (isWhatsApp && isGroupConversation && !isGroupSummary) return;

        CharSequence titleCs = extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence textCs = extras.getCharSequence(Notification.EXTRA_TEXT);
        CharSequence bigTextCs = extras.getCharSequence(Notification.EXTRA_BIG_TEXT);

        String title = titleCs != null ? titleCs.toString().trim() : "Customer";
        String text = bigTextCs != null ? bigTextCs.toString().trim()
                : (textCs != null ? textCs.toString().trim() : "");

        List<StyleMessage> styleMessages = extractStyleMessages(notification);
        List<Notification.Action> actions = notification.actions != null
                ? new ArrayList<>(Arrays.asList(notification.actions))
                : null;
        Notification.Action replyAction = findQuickReplyAction(actions);

        String lowerTitle = title.toLowerCase(Locale.ROOT);
        if (!isWhatsApp) {
            if (lowerTitle.equals("shopee") || lowerTitle.equals("shopee indonesia") || SELLER_APP_TITLE.matcher(lowerTitle).matches()) {
                if (!styleMessages.isEmpty()) {
                    handleGroupSummary(database, settings, "Pembeli Shopee", styleMessages, channel);
                    return;
                }
                int colonIdx = text.indexOf(':');
                if (colonIdx > 0 && colonIdx < 30) {
                    title = text.substring(0, colonIdx).trim();
                    text = text.substring(colonIdx + 1).trim();
                } else {
                    title = "Pembeli Shopee";
                }
            }
        }

        String lowerText = text.toLowerCase(Locale.ROOT);
        if (lowerText.contains("memeriksa pesan baru") || lowerText.contains("checking for new messages")) {
            return;
        }

        if (isGroupSummary) {
            handleGroupSummary(database, settings, title, styleMessages, channel);
            return;
        }

        if (text.isEmpty()) return;

        boolean hasMessages = !styleMessages.isEmpty();
        boolean isMessageCategory = Notification.CATEGORY_MESSAGE.equals(notification.category)
                || Notification.CATEGORY_EMAIL.equals(notification.category);
        if (notification.category != null && !isMessageCategory && !hasMessages && replyAction == null) {
            return;
        }

        if (isPromoOrMarketingNotification(title, text, hasMessages)) {
            return;
        }

        if (isSystemOrSelfTitle(title, settings)) {
            return;
        }

        if (isWhatsApp && replyAction == null && !hasMessages && notification.category != null) {
            return;
        }

        if (isSelfEchoText(text, settings)) {
            return;
        }

        if (isOtpPattern(text)) {
            Log.w(TAG, "OTP Shield: verification code dropped locally on-device.");
            return;
        }

        String threadId = channel + ":" + title;
        String threadKey = threadId.toLowerCase(Locale.ROOT).trim();

        String lastSent = lastRepliedTextByThread.get(threadKey);
        if (lastSent != null && text.equalsIgnoreCase(lastSent.trim())) {
            return;
        }

        if (database.isDuplicateRecentIncoming(threadId, text, 15_000L)) {
            return;
        }

        recordLiveChannelSignal(database, isWhatsApp);

        if (notification.contentIntent != null && !title.isEmpty()) {
            cachedContentIntentsByThread.put(threadKey, notification.contentIntent);
        }
        if (replyAction != null) {
            cachedActionsByThread.put(threadKey, replyAction);
        }

        database.insertMessage(threadId, title, channel, "in", text);
        processAutonomousMessage(title, channel, text, replyAction);
    }

    private void handleGroupSummary(ReplyForgeDb database, JSONObject settings, String fallbackTitle,
                                    List<StyleMessage> messages, String channel) {
        if (messages == null || messages.isEmpty()) return;
        boolean isWhatsApp = "whatsapp".equals(channel);
        int processed = 0;

        for (StyleMessage msg : messages) {
            if (msg == null) continue;
            String body = msg.text != null ? msg.text.trim() : "";
            if (body.isEmpty()) continue;

            String sender = (msg.sender != null && !msg.sender.trim().isEmpty())
                    ? msg.sender.trim()
                    : fallbackTitle;
            String lowerSender = sender.toLowerCase(Locale.ROOT);
            if (!isWhatsApp && (lowerSender.equals("shopee") || lowerSender.equals("shopee indonesia") || SELLER_APP_TITLE.matcher(lowerSender).matches())) {
                sender = "Pembeli Shopee";
            }
            if (isSystemOrSelfTitle(sender, settings)) continue;
            if (isSelfEchoText(body, settings)) continue;
            if (isOtpPattern(body)) continue;
            if (isPromoOrMarketingNotification(sender, body, false)) continue;

            String threadId = channel + ":" + sender;
            if (database.isDuplicateRecentIncoming(threadId, body, 20_000L)) continue;

            recordLiveChannelSignal(database, isWhatsApp);
            database.insertMessage(threadId, sender, channel, "in", body);
            processAutonomousMessage(sender, channel, body, null);
            processed++;
        }

        if (processed > 0) {
            Log.i(TAG, "Processed " + processed + " buyer message(s) from grouped summary.");
        }
    }

    private void recordLiveChannelSignal(ReplyForgeDb database, boolean isWhatsApp) {
        String key = isWhatsApp ? "wa_last_signal_at" : "shopee_last_signal_at";
        database.setSetting(key, String.valueOf(System.currentTimeMillis()));
    }

    private boolean isSystemOrSelfTitle(String title, JSONObject settings) {
        if (title == null || title.trim().isEmpty()) return true;
        String lower = title.toLowerCase(Locale.ROOT).trim();
        String storeName = settings.optString("storeName", "").toLowerCase(Locale.ROOT).trim();
        if (lower.equals("anda") || lower.equals("you")
                || lower.equals("whatsapp") || lower.equals("whatsapp business")) {
            return true;
        }
        return !storeName.isEmpty() && lower.equals(storeName);
    }

    private boolean isSelfEchoText(String text, JSONObject settings) {
        if (text == null) return true;
        String trimmed = text.trim();
        String storeName = settings.optString("storeName", "").trim();
        if (trimmed.startsWith("Anda:") || trimmed.startsWith("You:")) return true;
        return !storeName.isEmpty() && trimmed.startsWith(storeName + ":");
    }

    private void processAutonomousMessage(String buyer, String channel, String text,
                                          Notification.Action replyAction) {
        PowerManager.WakeLock wakeLock = null;
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ReplyForge:AgentProcessing");
                wakeLock.acquire(30_000L);
            }
        } catch (Exception ignored) {}

        final PowerManager.WakeLock finalLock = wakeLock;
        final String threadId = channel + ":" + buyer;
        final String threadKey = threadId.toLowerCase(Locale.ROOT).trim();

        executor.execute(() -> {
            try {
                Thread.currentThread().setPriority(Thread.MAX_PRIORITY);
                ReplyForgeDb database = database();
                if (database == null) return;
                if (database.isThreadPaused(threadId)) return;

                ReplyForgeAiEngine.AiResponse response =
                        ReplyForgeAiEngine.processBuyerMessage(this, buyer, text, threadId);

                ReplyForgeAiEngine.AnomalyStatus reviewStatus = response.getAnomalyStatus();
                if (reviewStatus == ReplyForgeAiEngine.AnomalyStatus.NEEDS_REVIEW) {
                    database.addAlert(threadId, buyer, channel, "NEEDS_REVIEW", "high",
                            response.anomalyTitle, response.anomalyReason, text, 0, null);
                    showSellerAlert(threadId, buyer, channel, "Perlu ditinjau manual",
                            "Chat dari " + buyer + ": \"" + text + "\"");
                    return;
                }
                if (reviewStatus == ReplyForgeAiEngine.AnomalyStatus.BLOCKED) {
                    database.addAlert(threadId, buyer, channel, "BLOCKED", "high",
                            response.anomalyTitle, response.anomalyReason, text, 0, null);
                    showSellerAlert(threadId, buyer, channel, "Pesan mencurigakan diblokir",
                            "Link/APK dari " + buyer + " ditahan otomatis.");
                    return;
                }

                if (response.isAnomaly) {
                    database.addAlert(threadId, buyer, channel, response.anomalyKind, "high",
                            response.anomalyTitle, response.anomalyReason, text,
                            response.requestedQty, response.sku);
                    showSellerAlert(threadId, buyer, channel, response.anomalyTitle,
                            response.anomalyReason + "\nChat: \"" + text + "\"");
                }

                if (response.reply != null && !response.reply.trim().isEmpty()) {
                    String replyText = response.reply.trim();
                    if ("shopee".equalsIgnoreCase(channel)) {
                        database.insertMessage(threadId, buyer, channel, "out", replyText);
                        showSellerReplyDraftNotification(threadId, buyer, channel, text, replyText);
                    } else {
                        String mode = database.getSettings().optString("mode", "autopilot");
                        Notification.Action effectiveAction = replyAction != null
                                ? replyAction
                                : cachedActionsByThread.get(threadKey);

                        if ("autopilot".equalsIgnoreCase(mode) && effectiveAction != null && !response.isAnomaly) {
                            lastRepliedTextByThread.put(threadKey, replyText);
                            sendRemoteInputReply(effectiveAction, replyText);
                            database.insertMessage(threadId, buyer, channel, "out", replyText);
                        } else {
                            database.insertMessage(threadId, buyer, channel, "out", replyText);
                            showSellerReplyDraftNotification(threadId, buyer, channel, text, replyText);
                        }
                    }
                }
            } catch (Exception e) {
                Log.e(TAG, "Error processing autonomous message", e);
            } finally {
                if (finalLock != null && finalLock.isHeld()) {
                    try { finalLock.release(); } catch (Exception ignored) {}
                }
            }
        });
    }

    private PendingIntent createChatPendingIntent(String threadId, String buyer, String channel) {
        Intent it = new Intent(this, ChatDetailActivity.class);
        it.putExtra("thread_id", threadId);
        it.putExtra("buyer", buyer);
        it.putExtra("channel", channel);
        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(
                this,
                (threadId.hashCode() & 0x7fffffff) % 50000,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void showSellerReplyDraftNotification(String threadId, String buyer, String channel,
                                                  String incomingText, String draftReply) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        String label = "shopee".equalsIgnoreCase(channel) ? "Draf Shopee" : "Draf WA Business";
        Notification notif = new NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(label + " · " + buyer)
                .setContentText(draftReply)
                .setStyle(new NotificationCompat.BigTextStyle()
                        .bigText("Pembeli: \"" + incomingText + "\"\n\nDraf AI: \"" + draftReply + "\""))
                .setContentIntent(createChatPendingIntent(threadId, buyer, channel))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .build();
        nm.notify((int) (System.currentTimeMillis() % 10000) + 5000, notif);
    }

    private void showSellerAlert(String threadId, String buyer, String channel, String title, String body) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        Notification alert = new NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(createChatPendingIntent(threadId, buyer, channel))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .build();
        nm.notify((int) (System.currentTimeMillis() % 10000) + 2000, alert);
    }

    private void sendRemoteInputReply(Notification.Action action, String replyText) {
        RemoteInput[] remoteInputs = action.getRemoteInputs();
        if (remoteInputs == null) return;
        Intent intent = new Intent();
        Bundle bundle = new Bundle();
        for (RemoteInput input : remoteInputs) {
            bundle.putCharSequence(input.getResultKey(), replyText);
        }
        RemoteInput.addResultsToIntent(remoteInputs, intent, bundle);
        try {
            action.actionIntent.send(this, 0, intent);
        } catch (Exception e) {
            Log.e(TAG, "Failed sending RemoteInput reply: " + e.getMessage());
        }
    }

    public static boolean dispatchManualReply(String threadId, String buyer, String text, String channel) {
        if ("shopee".equalsIgnoreCase(channel)) {
            return false;
        }
        String key = (threadId != null && !threadId.isEmpty() ? threadId : ("whatsapp:" + buyer))
                .toLowerCase(Locale.ROOT).trim();
        Notification.Action action = cachedActionsByThread.get(key);
        if (action != null && activeInstance != null) {
            lastRepliedTextByThread.put(key, text);
            activeInstance.sendRemoteInputReply(action, text);
            return true;
        }
        return false;
    }

    private Notification.Action findQuickReplyAction(List<Notification.Action> actions) {
        if (actions == null) return null;
        for (Notification.Action action : actions) {
            if (action == null || action.getRemoteInputs() == null) continue;
            for (RemoteInput input : action.getRemoteInputs()) {
                if (input.getAllowFreeFormInput()) return action;
            }
        }
        return null;
    }

    private List<StyleMessage> extractStyleMessages(Notification notification) {
        List<StyleMessage> result = new ArrayList<>();
        try {
            NotificationCompat.MessagingStyle style =
                    NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification);
            if (style == null) return result;
            for (NotificationCompat.MessagingStyle.Message message : style.getMessages()) {
                if (message == null) continue;
                CharSequence senderCs = message.getSender();
                CharSequence textCs = message.getText();
                result.add(new StyleMessage(
                        senderCs != null ? senderCs.toString() : null,
                        textCs != null ? textCs.toString() : ""));
            }
        } catch (Exception e) {
            Log.w(TAG, "MessagingStyle extraction failed: " + e.getMessage());
        }
        return result;
    }

    private boolean isOtpPattern(String text) {
        if (text == null || text.isEmpty()) return false;
        String lower = text.toLowerCase(Locale.ROOT);
        if (!OTP_KEYWORD_PATTERN.matcher(lower).find()) return false;
        boolean hasWarning = lower.contains("jangan berikan")
                || lower.contains("rahasia")
                || lower.contains("hati-hati")
                || lower.contains("jangan bagikan")
                || lower.contains("berlaku");
        boolean hasDigits = OTP_DIGITS_PATTERN.matcher(lower).find();
        return hasWarning || hasDigits;
    }

    private boolean isPromoOrMarketingNotification(String title, String text, boolean hasMessages) {
        if (hasMessages) return false;
        String combined = (title + " " + text).toLowerCase(Locale.ROOT);
        return combined.contains("flash sale")
                || combined.contains("klaim voucher")
                || combined.contains("gratis ongkir")
                || combined.contains("promo spesial")
                || combined.contains("diskon hingga");
    }

    private ReplyForgeDb database() {
        if (db == null) {
            try {
                db = ReplyForgeDb.getInstance(this);
            } catch (Exception ignored) {}
        }
        return db;
    }
}
