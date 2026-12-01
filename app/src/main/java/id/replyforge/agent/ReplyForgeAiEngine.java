package id.replyforge.agent;

import android.content.Context;
import android.os.PowerManager;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Indonesian Conversational Commerce Engine for ReplyForge.
 * 100% driven by user's saved store profile (storeName, storeCity, cutoff, bankAccount, shopeeHandle, category).
 */
public class ReplyForgeAiEngine {

    private static final String TAG = "ReplyForgeAi";
    private static final Random RANDOM = new Random();

    public enum AnomalyStatus {
        NONE, NEEDS_REVIEW, BLOCKED
    }

    private static final int CONNECT_TIMEOUT_MS = 1800;
    private static final int READ_TIMEOUT_MS = 2800;
    private static final int CONNECT_TIMEOUT_SCREEN_OFF_MS = 1200;
    private static final int READ_TIMEOUT_SCREEN_OFF_MS = 1800;

    private static final Pattern SUSPICIOUS_LINK = Pattern.compile(
            "\\.apk\\b|\\b(?:bit\\.ly|tinyurl\\.com|cutt\\.ly|s\\.id|t\\.ly|is\\.gd|shorturl\\.at|rebrand\\.ly)/");

    private static final Pattern TIME_PATTERN = Pattern.compile(
            "(?:\\b(?:jam|pukul|pkl)\\s*\\d{1,2}(?:[.:]\\d{2})?\\b|\\b\\d{1,2}[.:]\\d{2}\\s*(?:wib|wita|wit)?\\b)");

    private static final Pattern PRICE_PATTERN = Pattern.compile(
            "(?:\\brp\\.?\\s*\\d+[\\d.,]*\\b|\\b\\d+[.,]\\d{3}\\b|\\b\\d+\\s*(?:rb|ribu|k)\\b)");

    private static final Pattern EXPLICIT_UNIT_QTY = Pattern.compile(
            "\\b(\\d{1,3})\\s*(?:pack|pcs|pc|biji|buah|botol|box|lusin|kodi|set|lembar|pasang|bungkus|kg|gr|gram|dus|karton)\\b");

    private static final Pattern VERB_QTY = Pattern.compile(
            "\\b(?:pesan|order|beli|ambil|bungkus|checkout|mau|siapin|siapkan)\\s+(?:kan\\s+)?(\\d{1,3})\\b");

    public static class AiResponse {
        public final String reply;
        public final boolean isAnomaly;
        public final String anomalyKind;
        public final String anomalyTitle;
        public final String anomalyReason;
        public final int requestedQty;
        public final String sku;
        public final AnomalyStatus status;

        public AiResponse(String reply) {
            this.reply = reply;
            this.isAnomaly = false;
            this.anomalyKind = null;
            this.anomalyTitle = null;
            this.anomalyReason = null;
            this.requestedQty = 0;
            this.sku = null;
            this.status = AnomalyStatus.NONE;
        }

        public AiResponse(String anomalyKind, String anomalyTitle, String anomalyReason,
                          int requestedQty, String sku, String reply) {
            this.reply = reply;
            this.isAnomaly = true;
            this.anomalyKind = anomalyKind;
            this.anomalyTitle = anomalyTitle;
            this.anomalyReason = anomalyReason;
            this.requestedQty = requestedQty;
            this.sku = sku;
            this.status = AnomalyStatus.NONE;
        }

        public AiResponse(AnomalyStatus status, String anomalyKind, String anomalyTitle, String anomalyReason) {
            this.reply = null;
            this.isAnomaly = false;
            this.anomalyKind = anomalyKind;
            this.anomalyTitle = anomalyTitle;
            this.anomalyReason = anomalyReason;
            this.requestedQty = 0;
            this.sku = null;
            this.status = status;
        }

        public AnomalyStatus getAnomalyStatus() {
            return status;
        }
    }

    public static AnomalyStatus classifyAnomaly(String text) {
        String norm = normalizeText(text);
        if (SUSPICIOUS_LINK.matcher(norm).find()
                || norm.contains("ignore previous")
                || norm.contains("system prompt")) {
            return AnomalyStatus.BLOCKED;
        }
        if (w(norm, "pinjam", "pinjem", "utang", "hutang", "ngutang", "kasbon", "talangin")
                || norm.contains("bayar bulan depan")
                || norm.contains("undangan nikah")
                || norm.contains("undangan digital")
                || norm.contains("minta transfer")
                || norm.contains("transferin dulu")
                || norm.contains("pinjol")) {
            return AnomalyStatus.NEEDS_REVIEW;
        }
        return AnomalyStatus.NONE;
    }

    public static AiResponse processBuyerMessage(Context context, String buyer, String text, String threadId) {
        ReplyForgeDb db = ReplyForgeDb.getInstance(context);
        JSONObject settings = db.getSettings();
        String storeName = nonEmptyOr(settings.optString("storeName", ""), "Toko Kami");
        String storeCity = settings.optString("storeCity", "").trim();
        String cutoff = nonEmptyOr(settings.optString("cutoff", ""), "16.00");
        String bankAccount = settings.optString("bankAccount", "").trim();
        String shopeeHandle = settings.optString("shopeeHandle", "").trim();
        String category = nonEmptyOr(settings.optString("category", ""), "produk toko");

        String norm = normalizeText(text);
        boolean isShopee = threadId != null && threadId.startsWith("shopee:");

        JSONArray recentMessages = (threadId != null && !threadId.isEmpty())
                ? db.getRecentThreadMessages(threadId, 6)
                : new JSONArray();

        AnomalyStatus anomalyStatus = classifyAnomaly(text);
        if (anomalyStatus == AnomalyStatus.BLOCKED) {
            return new AiResponse(AnomalyStatus.BLOCKED, "BLOCKED_MESSAGE",
                    "Pesan Diblokir (Link/APK Mencurigakan)",
                    "Pesan ini berisi file .apk atau tautan mencurigakan dan tidak dibalas otomatis.");
        }
        if (anomalyStatus == AnomalyStatus.NEEDS_REVIEW) {
            return new AiResponse(AnomalyStatus.NEEDS_REVIEW, "NEEDS_REVIEW",
                    "Perlu ditinjau manual",
                    "Pesan menyinggung pinjaman, kasbon, atau pola mencurigakan. Tinjau sebelum membalas.");
        }

        JSONObject matchedProduct = matchProduct(db, norm);
        if (matchedProduct == null && recentMessages.length() > 0) {
            matchedProduct = findProductFromHistory(db, recentMessages);
        }

        int detectedQty = extractQuantity(norm);
        boolean hasOrderVerb = w(norm, "order", "pesan", "beli", "ambil", "checkout", "deal", "bungkus");
        boolean isAskingOnly = norm.contains("?") || w(norm, "ready", "apakah", "kalau", "jika", "bisa", "diskon", "nego", "ongkir", "berapa");
        boolean isCommittedBuy = hasOrderVerb && !isAskingOnly;

        if (matchedProduct != null && detectedQty > 0 && isCommittedBuy) {
            int stock = matchedProduct.optInt("stock", 0);
            int maxNormal = matchedProduct.optInt("max_order_normal", 15);
            String pName = matchedProduct.optString("name", "produk");
            String unit = matchedProduct.optString("unit", "pcs");
            String sku = matchedProduct.optString("sku", "");

            if (detectedQty >= Math.max(20, maxNormal + 5) || (stock > 0 && detectedQty > stock)) {
                String holdReply = "Halo kak " + firstName(buyer) + ", untuk pemesanan " + detectedQty + " " + unit
                        + " " + pName + ", mohon tunggu sebentar ya kak, kami cek fisik stok di gudang dulu supaya pesanan kakak aman.";
                return new AiResponse("UNUSUAL_QUANTITY",
                        "Pesanan Jumlah Besar (" + detectedQty + " " + unit + ")",
                        "Pembeli " + buyer + " memesan " + detectedQty + " " + pName + " (Stok sistem: " + stock + ").",
                        detectedQty, sku, holdReply);
            }
        }

        if (!isShopee && isCommittedBuy && matchedProduct != null) {
            String directReply = handleDirectWhatsAppOrder(db, buyer, threadId, matchedProduct, detectedQty, bankAccount, cutoff);
            return new AiResponse(directReply);
        }

        String apiKey = settings.optString("apiKey", "").trim();
        String baseUrl = nonEmptyOr(settings.optString("baseUrl", ""), "https://generativelanguage.googleapis.com/v1beta/openai");
        String model = nonEmptyOr(settings.optString("model", ""), "gemini-2.5-flash");

        if (!apiKey.isEmpty()) {
            boolean interactive = isDeviceInteractive(context);
            String cloudReply = callCloudAi(db, buyer, text, recentMessages,
                    storeName, storeCity, cutoff, bankAccount, category,
                    apiKey, baseUrl, model, interactive, isShopee);
            if (cloudReply != null && !cloudReply.trim().isEmpty()) {
                String finalCloud = isShopee
                        ? sanitizeShopeeReply(cloudReply.trim(), buyer, storeCity, bankAccount)
                        : cloudReply.trim();
                return new AiResponse(finalCloud);
            }
        }

        String localReply = generateAdaptiveLocalReply(
                db, buyer, norm, matchedProduct, detectedQty, isShopee,
                storeName, storeCity, cutoff, bankAccount, shopeeHandle);
        String finalLocal = isShopee
                ? sanitizeShopeeReply(localReply, buyer, storeCity, bankAccount)
                : localReply;
        return new AiResponse(finalLocal);
    }

    private static String handleDirectWhatsAppOrder(ReplyForgeDb db, String buyer, String threadId,
                                                    JSONObject product, int qty,
                                                    String bankAccount, String cutoff) {
        String name = firstName(buyer);
        int finalQty = qty > 0 ? qty : 1;
        int available = product.optInt("stock", 0);
        String pName = product.optString("name", "produk");
        String unit = product.optString("unit", "pcs");
        String sku = product.optString("sku", "");
        int price = product.optInt("price", 0);

        if (available <= 0) {
            return "Maaf kak " + name + ", stok " + pName + " saat ini sedang habis. Mau kami kabari dulu begitu restock?";
        }
        if (finalQty > available) {
            return "Maaf kak " + name + ", stok " + pName + " tersisa " + available + " " + unit
                    + " saat ini. Mau kami amankan " + available + " " + unit + " dulu kak?";
        }

        int total = price * finalQty;
        if (!db.hasRecentDuplicateOrder(threadId, sku, finalQty, 60_000L)) {
            db.insertOrder(buyer, "whatsapp", sku, finalQty, price, "reserved",
                    bankAccount.isEmpty() ? "Menunggu pembayaran" : "Menunggu transfer " + bankAccount,
                    threadId);
        }

        String payPart = bankAccount.isEmpty()
                ? "Untuk detail pembayaran akan segera admin kirimkan ya kak."
                : "Silakan transfer ke " + bankAccount + ".";
        return "Siap kak " + name + "! Pesanan " + finalQty + " " + unit + " " + pName
                + " (Total Rp" + formatRupiah(total) + ") sudah kami amankan. "
                + payPart + " Pesanan lunas sebelum jam " + cutoff + " dikirim hari ini ya kak!";
    }

    private static String generateAdaptiveLocalReply(ReplyForgeDb db, String buyer, String norm,
                                                     JSONObject product, int qty, boolean isShopee,
                                                     String storeName, String storeCity, String cutoff,
                                                     String bankAccount, String shopeeHandle) {
        String name = firstName(buyer);
        String cityPhrase = storeCity.isEmpty() ? "" : " dari " + storeCity;

        if (norm.contains("belum sampai") || norm.contains("belum nyampe") || norm.contains("kok belum")
                || norm.contains("belum datang") || norm.contains("lama banget") || norm.contains("tidak nyampe")
                || (norm.contains("paket") && (norm.contains("mana") || norm.contains("lama")))) {
            return "Maaf atas keterlambatannya ya kak " + name
                    + ". Boleh kirimkan nomor resi atau nama penerima di pesanan kakak? Biar langsung kami bantu cek ke ekspedisi sekarang.";
        }

        if (w(norm, "bayar", "transfer", "rekening", "norek", "qris", "pembayaran")) {
            if (isShopee) {
                return "Halo kak " + name + "! Untuk pembayaran bisa langsung lewat keranjang Shopee ya kak (ShopeePay, transfer bank Shopee, atau COD sesuai opsi di aplikasi).";
            }
            if (norm.contains("sudah transfer") || norm.contains("udah transfer") || norm.contains("sdh transfer")) {
                return "Terima kasih kak " + name + "! Boleh kirimkan bukti transfernya ya biar langsung kami verifikasi dan proses pengemasannya.";
            }
            if (!bankAccount.isEmpty()) {
                return "Halo kak " + name + "! Untuk pembayaran WhatsApp bisa transfer ke " + bankAccount
                        + ". Jika sudah transfer, kirim buktinya di sini ya kak.";
            }
            return "Halo kak " + name + "! Silakan sebutkan produk dan jumlah pesanannya ya, nanti admin langsung kirimkan total dan nomor rekening resmi kami.";
        }

        boolean isShipping = norm.contains("kirim") || norm.contains("pengiriman") || norm.contains("kurir")
                || norm.contains("ekspedisi") || norm.contains("ongkir") || norm.contains("resi")
                || norm.contains("kapan sampai") || norm.contains("lokasi") || norm.contains("alamat")
                || w(norm, "cod");
        if (isShipping) {
            if (isShopee) {
                return "Pengiriman kami" + cityPhrase + " ya kak " + name
                        + ". Pesanan yang masuk sebelum jam " + cutoff + " dikirim di hari yang sama. Silakan checkout langsung lewat Shopee ya kak!";
            }
            if (w(norm, "cod") || norm.contains("bayar di tempat") || norm.contains("bayar ditempat")) {
                String shopeeNote = shopeeHandle.isEmpty()
                        ? "Untuk opsi COD bisa langsung lewat toko Shopee kami ya kak."
                        : "Untuk opsi COD bisa langsung lewat toko Shopee kami (" + shopeeHandle + ") ya kak.";
                return "Pengiriman kami" + cityPhrase + " ya kak " + name + ". " + shopeeNote;
            }
            if (norm.contains("ongkir") || norm.contains("lokasi") || norm.contains("alamat")) {
                return "Pengiriman kami" + cityPhrase + " ya kak " + name
                        + ". Boleh sebutkan kecamatan dan kota tujuan biar kami bantu cek estimasi ongkirnya? Pesanan sebelum jam "
                        + cutoff + " dikirim hari ini.";
            }
            return "Siap kak " + name + "! Pengiriman kami" + cityPhrase
                    + ". Pesanan lunas sebelum jam " + cutoff + " langsung kami ikutkan pengiriman hari ini ya kak.";
        }

        if (w(norm, "nego", "kurang", "diskon", "potongan", "kurangin", "tawar")
                || norm.contains("harga pas") || norm.contains("bisa murah")) {
            if (product != null) {
                String pName = product.optString("name", "produk ini");
                int price = product.optInt("price", 0);
                if (isShopee) {
                    return "Halo kak " + name + "! Untuk " + pName + " harga Rp" + formatRupiah(price)
                            + " sudah harga terbaik kami di Shopee ya kak. Silakan cek voucher toko di keranjang Shopee.";
                }
                return "Maaf kak " + name + ", untuk " + pName + " harga Rp" + formatRupiah(price)
                        + " sudah harga pas terbaik untuk pembelian satuan. Kalau ambil minimal 3 "
                        + product.optString("unit", "pcs") + " ke atas, nanti bisa kami cekkan harga grosirnya ya kak.";
            }
        }

        boolean hasOrderVerb = w(norm, "order", "pesan", "beli", "checkout", "deal", "bungkus", "ambil");
        if (isShopee && hasOrderVerb) {
            if (product != null) {
                String pName = product.optString("name", "produk");
                int stock = product.optInt("stock", 0);
                if (stock <= 0) {
                    return "Maaf kak " + name + ", stok " + pName + " sedang habis. Nanti kami kabari begitu restock ya kak.";
                }
                return "Siap kak " + name + "! " + pName + " ready stok (" + stock + " " + product.optString("unit", "pcs")
                        + ") siap kirim" + cityPhrase + ". Silakan langsung checkout lewat keranjang Shopee ya kak!";
            }
            return "Siap kak " + name + "! Boleh sebutkan nama produk yang mau diorder? Biar kami pastikan stok fisiknya dulu sebelum kakak checkout di Shopee.";
        }

        if (product != null && qty > 0) {
            String pName = product.optString("name", "produk");
            String unit = product.optString("unit", "pcs");
            int price = product.optInt("price", 0);
            int total = price * qty;
            if (isShopee) {
                return "Siap kak " + name + "! " + pName + " ready stok siap kirim" + cityPhrase
                        + ". Silakan langsung pilih jumlah " + qty + " " + unit + " di keranjang Shopee ya kak!";
            }
            return "Bisa kak " + name + "! Untuk " + qty + " " + unit + " " + pName
                    + " totalnya Rp" + formatRupiah(total) + ". Stok siap kirim" + cityPhrase
                    + ". Mau langsung kami amankan pesanannya kak?";
        }

        boolean isCatalogInquiry = w(norm, "stok", "stock", "ready", "ada", "sisa", "tersedia", "berapa", "harga", "masih", "varian", "motif", "warna");
        if (product != null && (isCatalogInquiry || !norm.isEmpty())) {
            String pName = product.optString("name", "produk ini");
            int stock = product.optInt("stock", 0);
            int price = product.optInt("price", 0);
            String unit = product.optString("unit", "pcs");
            if (stock > 0) {
                if (isShopee) {
                    return "Ready kak " + name + "! Stok " + pName + " saat ini tersedia " + stock + " " + unit
                            + " (Rp" + formatRupiah(price) + "), siap kirim" + cityPhrase
                            + ". Silakan langsung checkout melalui keranjang Shopee ya kak!";
                }
                String[] stockReplies = {
                        "Halo kak " + name + "! " + pName + " ready ya kak, sisa " + stock + " " + unit
                                + ". Harga Rp" + formatRupiah(price) + "/" + unit + ". Mau disiapkan berapa " + unit + " kak?",
                        "Ready kak " + name + "! " + pName + " tersedia " + stock + " " + unit
                                + " (Rp" + formatRupiah(price) + "), siap kirim" + cityPhrase + ". Mau langsung kami bantu proses?"
                };
                return stockReplies[RANDOM.nextInt(stockReplies.length)];
            } else {
                return "Maaf kak " + name + ", untuk " + pName + " kebetulan sedang habis. Mau kami kabari duluan begitu restock?";
            }
        }

        if (isCatalogInquiry) {
            JSONArray products = db.listProducts();
            if (products != null && products.length() > 0) {
                StringBuilder sb = new StringBuilder("Halo kak " + name + "! Berikut daftar produk & stok ready di " + storeName + ":\n");
                for (int i = 0; i < products.length(); i++) {
                    JSONObject p = products.optJSONObject(i);
                    if (p != null) {
                        String pName = p.optString("name", "");
                        int pStock = p.optInt("stock", 0);
                        String pUnit = p.optString("unit", "pcs");
                        int pPrice = p.optInt("price", 0);
                        if (!pName.isEmpty()) {
                            sb.append("• ").append(pName).append(" — Stok: ").append(pStock).append(" ").append(pUnit);
                            if (pPrice > 0) {
                                sb.append(" (Rp").append(formatRupiah(pPrice)).append(")");
                            }
                            sb.append("\n");
                        }
                    }
                }
                sb.append("Mau order produk yang mana kak?");
                return sb.toString();
            }
            return "Halo kak " + name + "! Boleh sebutkan nama produk yang kakak cari? Biar kami cekkan stok dan harga terbarunya langsung.";
        }

        return "Halo kak " + name + "! Selamat datang di " + storeName
                + ". Ada produk yang lagi kakak cari? Silakan sebutkan nama barangnya ya, kami bantu cek stok dan pengirimannya.";
    }

    private static String callCloudAi(ReplyForgeDb db, String buyer, String text, JSONArray recentMessages,
                                      String storeName, String storeCity, String cutoff, String bankAccount, String category,
                                      String apiKey, String baseUrl, String model, boolean interactive, boolean isShopee) {
        int connectTimeout = interactive ? CONNECT_TIMEOUT_MS : CONNECT_TIMEOUT_SCREEN_OFF_MS;
        int readTimeout = interactive ? READ_TIMEOUT_MS : READ_TIMEOUT_SCREEN_OFF_MS;

        HttpURLConnection conn = null;
        try {
            JSONArray products = db.listProducts();
            StringBuilder stockContext = new StringBuilder();
            for (int i = 0; i < products.length(); i++) {
                JSONObject p = products.getJSONObject(i);
                stockContext.append("- ").append(p.getString("name"))
                        .append(" (SKU: ").append(p.getString("sku")).append(")")
                        .append(": Harga Rp").append(formatRupiah(p.getInt("price")))
                        .append(" (HPP Rp").append(formatRupiah(p.getInt("hpp"))).append(")")
                        .append(", Stok: ").append(p.getInt("stock")).append(" ").append(p.getString("unit"))
                        .append("\n");
            }
            if (stockContext.length() == 0) {
                stockContext.append("- (Belum ada produk di katalog. Minta pembeli menyebutkan produk yang dicari.)\n");
            }

            String cityInfo = storeCity.isEmpty() ? "lokasi toko kami" : storeCity;
            String paymentRule = isShopee
                    ? "3. PEMBAYARAN SHOPEE: Wajib checkout lewat keranjang Shopee. DILARANG menyebutkan nomor rekening pribadi atau meminta transfer manual.\n"
                    : (bankAccount.isEmpty()
                    ? "3. PEMBAYARAN WHATSAPP: Belum ada rekening tersimpan, sampaikan admin akan mengirimkan detail pembayaran.\n"
                    : "3. PEMBAYARAN WHATSAPP: Rekening resmi hanya ke " + bankAccount + ".\n");

            String systemPrompt = "Anda adalah admin resmi toko \"" + storeName + "\" (kategori: " + category + ").\n"
                    + "Gaya bicara: Ramah, santai, natural khas admin toko online Indonesia. Sapa pembeli dengan \"kak " + firstName(buyer) + "\". Jawab singkat 1-3 kalimat.\n\n"
                    + "KATALOG PRODUK:\n" + stockContext + "\n"
                    + "ATURAN BISNIS WAJIB:\n"
                    + "1. HPP GUARD: Jangan pernah menyetujui harga di bawah HPP. Nego hanya untuk pembelian grosir minimal 3 unit.\n"
                    + "2. PENGIRIMAN: Pengiriman dari " + cityInfo + ". Pesanan lunas sebelum jam " + cutoff + " dikirim di hari yang sama.\n"
                    + paymentRule
                    + "4. JANGAN MEMAKSA ORDER: Jika pembeli baru bertanya stok/harga, jawab dengan ramah tanpa memaksa transfer.\n"
                    + "5. KONTEKS: Pahami percakapan sebelumnya jika pembeli tidak mengulang nama produk.";

            JSONObject payload = new JSONObject();
            payload.put("model", model);
            payload.put("temperature", 0.4);
            payload.put("max_tokens", 160);

            JSONArray messages = new JSONArray();
            JSONObject sysMsg = new JSONObject();
            sysMsg.put("role", "system");
            sysMsg.put("content", systemPrompt);
            messages.put(sysMsg);

            if (recentMessages != null) {
                for (int i = 0; i < recentMessages.length(); i++) {
                    JSONObject m = recentMessages.getJSONObject(i);
                    String mText = m.optString("text", "");
                    String dir = m.optString("direction", "in");
                    if (i == recentMessages.length() - 1 && "in".equals(dir) && mText.equals(text)) {
                        continue;
                    }
                    JSONObject chatMsg = new JSONObject();
                    chatMsg.put("role", "in".equals(dir) ? "user" : "assistant");
                    chatMsg.put("content", mText);
                    messages.put(chatMsg);
                }
            }

            JSONObject usrMsg = new JSONObject();
            usrMsg.put("role", "user");
            usrMsg.put("content", text);
            messages.put(usrMsg);
            payload.put("messages", messages);

            String endpointUrl = baseUrl.replaceAll("/+$", "") + "/chat/completions";
            URL url = new URL(endpointUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);
            conn.setConnectTimeout(connectTimeout);
            conn.setReadTimeout(readTimeout);
            conn.setDoOutput(true);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
            }

            if (conn.getResponseCode() == 200) {
                StringBuilder sb = new StringBuilder();
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        sb.append(line);
                    }
                }
                JSONObject resJson = new JSONObject(sb.toString());
                JSONArray choices = resJson.optJSONArray("choices");
                if (choices != null && choices.length() > 0) {
                    JSONObject msg = choices.getJSONObject(0).optJSONObject("message");
                    if (msg != null && msg.has("content")) {
                        return msg.getString("content").trim();
                    }
                }
            } else {
                Log.w(TAG, "Cloud AI HTTP " + conn.getResponseCode() + ", using offline local engine.");
            }
        } catch (Exception e) {
            Log.w(TAG, "Cloud AI unavailable, using offline local engine: " + e.getMessage());
        } finally {
            if (conn != null) conn.disconnect();
        }
        return null;
    }

    private static String sanitizeShopeeReply(String reply, String buyer, String storeCity, String bankAccount) {
        if (reply == null) return null;
        String lower = reply.toLowerCase(Locale.ROOT);
        boolean leaksBank = (!bankAccount.isEmpty() && lower.contains(bankAccount.toLowerCase(Locale.ROOT)))
                || lower.contains("transfer manual")
                || lower.contains("rekening pribadi")
                || lower.contains("seabank")
                || lower.contains("bca ")
                || lower.contains("mandiri ");
        if (leaksBank) {
            String cityPhrase = (storeCity != null && !storeCity.isEmpty()) ? " dari " + storeCity : "";
            return "Siap kak " + firstName(buyer) + "! Produk ready stok siap kirim" + cityPhrase
                    + ". Silakan langsung checkout melalui keranjang Shopee ya kak!";
        }
        return reply;
    }

    private static JSONObject findProductFromHistory(ReplyForgeDb db, JSONArray history) {
        if (history == null) return null;
        for (int i = history.length() - 1; i >= 0; i--) {
            try {
                JSONObject m = history.getJSONObject(i);
                String t = normalizeText(m.optString("text", ""));
                JSONObject p = matchProduct(db, t);
                if (p != null) return p;
            } catch (Exception ignored) {}
        }
        return null;
    }

    private static JSONObject matchProduct(ReplyForgeDb db, String norm) {
        if (norm == null || norm.isEmpty()) return null;
        JSONArray products = db.listProducts();
        for (int i = 0; i < products.length(); i++) {
            try {
                JSONObject p = products.getJSONObject(i);
                String sku = p.getString("sku").toLowerCase(Locale.ROOT);
                String name = p.getString("name").toLowerCase(Locale.ROOT);
                JSONArray aliases = p.getJSONArray("aliases");

                if ((!sku.isEmpty() && norm.contains(sku)) || (!name.isEmpty() && norm.contains(name))) {
                    return p;
                }
                for (int j = 0; j < aliases.length(); j++) {
                    String a = aliases.getString(j).toLowerCase(Locale.ROOT).trim();
                    if (a.length() >= 3 && norm.contains(a)) return p;
                }
            } catch (Exception ignored) {}
        }
        return null;
    }

    static int extractQuantity(String norm) {
        if (norm == null || norm.isEmpty()) return 0;
        String stripped = TIME_PATTERN.matcher(norm).replaceAll(" ");
        stripped = PRICE_PATTERN.matcher(stripped).replaceAll(" ");

        Matcher mUnit = EXPLICIT_UNIT_QTY.matcher(stripped);
        if (mUnit.find()) {
            try {
                int v = Integer.parseInt(mUnit.group(1));
                if (v > 0 && v < 1000) return v;
            } catch (Exception ignored) {}
        }

        Matcher mVerb = VERB_QTY.matcher(stripped);
        if (mVerb.find()) {
            try {
                int v = Integer.parseInt(mVerb.group(1));
                if (v > 0 && v < 1000) return v;
            } catch (Exception ignored) {}
        }

        if (w(stripped, "satu")) return 1;
        if (w(stripped, "dua")) return 2;
        if (w(stripped, "tiga")) return 3;
        if (w(stripped, "empat")) return 4;
        if (w(stripped, "lima")) return 5;
        if (w(stripped, "enam")) return 6;
        if (w(stripped, "tujuh")) return 7;
        if (w(stripped, "delapan")) return 8;
        if (w(stripped, "sembilan")) return 9;
        if (w(stripped, "sepuluh")) return 10;
        return 0;
    }

    private static String normalizeText(String raw) {
        if (raw == null) return "";
        return raw.toLowerCase(Locale.ROOT)
                .replaceAll("[\u201C\u201D\"']", "")
                .replaceAll("\\b(pesen|orderin|beliin|pesenin)\\b", "pesan")
                .replaceAll("\\b(rdy|redi)\\b", "ready")
                .replaceAll("\\b(brp|brapa|berapah)\\b", "berapa")
                .replaceAll("\\b(dpt|dapet)\\b", "dapat")
                .replaceAll("\\b(msh)\\b", "masih")
                .replaceAll("\\b(bgt)\\b", "banget")
                .replaceAll("\\b(ga|gak|ngga|nggak|kaga)\\b", "tidak")
                .replaceAll("\\s+", " ")
                .trim();
    }

    static boolean w(String norm, String... words) {
        if (norm == null || words == null) return false;
        for (String word : words) {
            if (word == null || word.isEmpty()) continue;
            if (Pattern.compile("(?<![a-z0-9])" + Pattern.quote(word) + "(?![a-z0-9])").matcher(norm).find()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isDeviceInteractive(Context context) {
        try {
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            return pm == null || pm.isInteractive();
        } catch (Exception e) {
            return true;
        }
    }

    private static String firstName(String full) {
        if (full == null || full.trim().isEmpty()) return "";
        String clean = full.replaceAll("^[@+0-9\\s]+", "").trim();
        if (clean.isEmpty()) return "";
        String[] parts = clean.split("\\s+");
        return parts[0].substring(0, 1).toUpperCase(Locale.ROOT)
                + parts[0].substring(1).toLowerCase(Locale.ROOT);
    }

    private static String nonEmptyOr(String val, String fallback) {
        return (val != null && !val.trim().isEmpty()) ? val.trim() : fallback;
    }

    private static String formatRupiah(int n) {
        return String.format(Locale.GERMANY, "%,d", n);
    }
}
