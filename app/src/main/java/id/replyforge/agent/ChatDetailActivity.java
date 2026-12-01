package id.replyforge.agent;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Conversation detail screen for WhatsApp Business (Autopilot) and Shopee Seller (Smart Copilot).
 * - Strict thread_id filtering (never mixes messages from same-named buyers across channels)
 * - Persistent DiffUtil adapter (never flickers or forces scroll position on periodic refresh)
 * - 100% dynamic storeName & storeCity on order confirmation
 */
public class ChatDetailActivity extends AppCompatActivity {

    private String threadId;
    private String buyer;
    private String channel;
    private boolean isWhatsApp;

    private LinearLayout llRoot;
    private TextView tvBuyer, tvHandle, tvTakeover, tvReviewChip;
    private Button btnResumeAi, btnManualSend;
    private LinearLayout llNeedsReview;
    private RecyclerView rvMessages;
    private LinearLayout llFloatingOrder;
    private TextView tvOrderTitle, tvOrderTotal, tvOrderItems;
    private Button btnConfirmPaid, btnCancelOrder;
    private View llShopeeCopilot;
    private Button btnOpenShopeeChat, btnConfirmShopeeCheckout;
    private EditText etInput;
    private ImageButton btnBack, btnSend;

    private ReplyForgeDb db;
    private ChatMessageAdapter messageAdapter;
    private LinearLayoutManager layoutManager;
    private boolean initialScrollDone = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresher = new Runnable() {
        @Override
        public void run() {
            loadMessages(false);
            loadActiveOrder();
            handler.postDelayed(this, 2500L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_chat_detail);

        db = ReplyForgeDb.getInstance(this);

        threadId = getIntent().getStringExtra("thread_id");
        buyer = getIntent().getStringExtra("buyer");
        channel = getIntent().getStringExtra("channel");

        if (buyer == null || buyer.trim().isEmpty()) buyer = "Pembeli";
        if (channel == null || channel.trim().isEmpty()) channel = "whatsapp";
        if (threadId == null || threadId.trim().isEmpty()) threadId = channel + ":" + buyer;
        isWhatsApp = "whatsapp".equalsIgnoreCase(channel);

        llRoot = findViewById(R.id.ll_chat_detail_root);
        btnBack = findViewById(R.id.btn_chat_back);
        tvBuyer = findViewById(R.id.tv_detail_buyer);
        tvHandle = findViewById(R.id.tv_detail_handle);
        tvTakeover = findViewById(R.id.tv_detail_takeover);
        btnResumeAi = findViewById(R.id.btn_resume_ai);
        llNeedsReview = findViewById(R.id.ll_needs_review);
        tvReviewChip = findViewById(R.id.tv_review_chip);
        btnManualSend = findViewById(R.id.btn_manual_send);
        rvMessages = findViewById(R.id.rv_messages);
        llFloatingOrder = findViewById(R.id.ll_floating_order);
        tvOrderTitle = findViewById(R.id.tv_order_banner_title);
        tvOrderTotal = findViewById(R.id.tv_order_banner_total);
        tvOrderItems = findViewById(R.id.tv_order_banner_items);
        btnConfirmPaid = findViewById(R.id.btn_order_confirm_paid);
        btnCancelOrder = findViewById(R.id.btn_order_cancel);
        llShopeeCopilot = findViewById(R.id.ll_shopee_copilot_bar);
        btnOpenShopeeChat = findViewById(R.id.btn_open_shopee_chat);
        btnConfirmShopeeCheckout = findViewById(R.id.btn_confirm_shopee_checkout);
        etInput = findViewById(R.id.et_chat_input);
        btnSend = findViewById(R.id.btn_chat_send);

        UiMotion.attachPressScale(btnBack);
        UiMotion.attachPressScale(btnSend);
        UiMotion.attachPressScale(btnOpenShopeeChat);
        UiMotion.attachPressScale(btnConfirmShopeeCheckout);
        UiMotion.attachPressScale(btnConfirmPaid);
        UiMotion.attachPressScale(btnCancelOrder);

        llRoot.setBackgroundColor(ContextCompat.getColor(
                this, isWhatsApp ? R.color.channel_wa_wash : R.color.channel_shopee_wash));

        tvBuyer.setText(buyer);
        tvHandle.setText(isWhatsApp ? R.string.channel_whatsapp_business : R.string.channel_shopee_seller);
        tvHandle.setBackground(ContextCompat.getDrawable(
                this, isWhatsApp ? R.drawable.bg_pill_wa : R.drawable.bg_pill_shopee));
        tvHandle.setTextColor(ContextCompat.getColor(
                this, isWhatsApp ? R.color.channel_wa : R.color.channel_shopee));

        layoutManager = new LinearLayoutManager(this);
        layoutManager.setStackFromEnd(true);
        rvMessages.setLayoutManager(layoutManager);
        messageAdapter = new ChatMessageAdapter(new JSONArray(), channel);
        rvMessages.setAdapter(messageAdapter);

        btnBack.setOnClickListener(v -> finish());

        tvTakeover.setOnClickListener(v -> {
            if (!isWhatsApp) return;
            boolean nextPaused = !db.isThreadPaused(threadId);
            db.setThreadPaused(threadId, buyer, channel, nextPaused);
            if (!nextPaused) {
                db.resolveAlertsForThread(threadId);
            }
            updateTakeoverUi(nextPaused);
        });

        btnResumeAi.setOnClickListener(v -> {
            db.setThreadPaused(threadId, buyer, channel, false);
            db.resolveAlertsForThread(threadId);
            updateTakeoverUi(false);
            loadMessages(false);
        });

        btnSend.setOnClickListener(v -> sendManualReply());

        btnManualSend.setOnClickListener(v -> {
            String text = etInput.getText().toString().trim();
            if (!text.isEmpty()) {
                sendManualReply();
            } else {
                etInput.requestFocus();
                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(etInput, InputMethodManager.SHOW_IMPLICIT);
                }
            }
        });

        if (!isWhatsApp) {
            llShopeeCopilot.setVisibility(View.VISIBLE);
            btnOpenShopeeChat.setOnClickListener(v -> openAndReplyInShopee());
            btnConfirmShopeeCheckout.setOnClickListener(v -> showShopeeCheckoutDialog());
            updateShopeeActionBar();
        } else {
            llShopeeCopilot.setVisibility(View.GONE);
        }

        updateTakeoverUi(db.isThreadPaused(threadId));
        loadMessages(true);
        loadActiveOrder();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(refresher);
        handler.post(refresher);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refresher);
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right);
    }

    private void sendManualReply() {
        String text = etInput.getText().toString().trim();
        if (text.isEmpty()) return;

        db.insertMessage(threadId, buyer, channel, "out", text);
        db.resolveAlertsForThread(threadId);

        if (!isWhatsApp) {
            copyToClipboard("Balasan Shopee", text);
            Toast.makeText(this, "Balasan disalin. Tempel & kirim di aplikasi Shopee.", Toast.LENGTH_LONG).show();
        } else {
            boolean sent = ReplyForgeNotificationService.dispatchManualReply(threadId, buyer, text, "whatsapp");
            Toast.makeText(this,
                    sent ? ("Balasan terkirim ke " + buyer) : "Balasan disimpan (menunggu notifikasi aktif WA Business untuk balas cepat).",
                    Toast.LENGTH_SHORT).show();
        }
        etInput.setText("");
        loadMessages(true);
    }

    private void loadMessages(boolean forceScrollBottom) {
        boolean nearBottom = isNearBottom();
        JSONArray filtered = db.listMessagesByThread(threadId);
        boolean appended = messageAdapter.submitList(filtered);

        if (filtered.length() > 0 && (forceScrollBottom || !initialScrollDone || (appended && nearBottom))) {
            rvMessages.scrollToPosition(filtered.length() - 1);
            initialScrollDone = true;
        }

        updateTakeoverUi(db.isThreadPaused(threadId));
        updateReviewUi(isThreadNeedsReview(filtered));
        if (!isWhatsApp) {
            updateShopeeActionBar();
        }
    }

    private boolean isNearBottom() {
        int total = messageAdapter.getItemCount();
        if (total <= 1) return true;
        int lastVisible = layoutManager.findLastVisibleItemPosition();
        return lastVisible >= total - 2;
    }

    private void updateTakeoverUi(boolean paused) {
        if (!isWhatsApp) {
            tvTakeover.setText("Smart Copilot");
            tvTakeover.setBackground(ContextCompat.getDrawable(this, R.drawable.bg_pill_shopee));
            tvTakeover.setTextColor(ContextCompat.getColor(this, R.color.channel_shopee));
            tvTakeover.setClickable(false);
            btnResumeAi.setVisibility(View.GONE);
            return;
        }

        if (paused) {
            tvTakeover.setText("AI Dijeda");
            tvTakeover.setBackground(ContextCompat.getDrawable(this, R.drawable.bg_pill_waiting));
            tvTakeover.setTextColor(ContextCompat.getColor(this, R.color.status_waiting));
            btnResumeAi.setVisibility(View.VISIBLE);
        } else {
            tvTakeover.setText("Autopilot");
            tvTakeover.setBackground(ContextCompat.getDrawable(this, R.drawable.bg_pill_connected));
            tvTakeover.setTextColor(ContextCompat.getColor(this, R.color.status_connected));
            btnResumeAi.setVisibility(View.GONE);
        }
    }

    private void updateReviewUi(boolean needsReview) {
        int vis = needsReview ? View.VISIBLE : View.GONE;
        UiMotion.setVisibilitySmooth(llRoot, llNeedsReview, vis);
        tvReviewChip.setVisibility(vis);
        btnManualSend.setVisibility(vis);
    }

    private boolean isThreadNeedsReview(JSONArray threadMessages) {
        if (threadMessages != null && threadMessages.length() > 0) {
            JSONObject last = threadMessages.optJSONObject(threadMessages.length() - 1);
            if (last != null) {
                if ("out".equalsIgnoreCase(last.optString("direction", ""))) {
                    return false;
                }
                if (ReplyForgeAiEngine.classifyAnomaly(last.optString("text", ""))
                        == ReplyForgeAiEngine.AnomalyStatus.NEEDS_REVIEW) {
                    return true;
                }
            }
        }
        return db.hasOpenReviewAlert(threadId);
    }

    private void loadActiveOrder() {
        if (!isWhatsApp) {
            llFloatingOrder.setVisibility(View.GONE);
            return;
        }

        JSONObject order = db.getActiveOrderByThread(threadId, buyer, channel);
        if (order == null) {
            UiMotion.setVisibilitySmooth(llRoot, llFloatingOrder, View.GONE);
            return;
        }

        int orderId = order.optInt("id", 0);
        String code = order.optString("code", "");
        int total = order.optInt("total", 0);

        StringBuilder sb = new StringBuilder();
        JSONArray items = order.optJSONArray("items");
        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i);
                if (it == null) continue;
                if (sb.length() > 0) sb.append(", ");
                sb.append(it.optInt("quantity", 1)).append("x ").append(it.optString("sku", "Produk"));
            }
        }

        tvOrderTitle.setText("Menunggu Pembayaran (" + code + ")");
        tvOrderTotal.setText("Rp" + String.format(Locale.GERMANY, "%,d", total));
        tvOrderItems.setText(sb.length() > 0 ? sb.toString() : "Rincian barang");
        UiMotion.setVisibilitySmooth(llRoot, llFloatingOrder, View.VISIBLE);

        btnConfirmPaid.setOnClickListener(v -> {
            db.updateOrderStatus(orderId, "paid");
            JSONObject settings = db.getSettings();
            String storeName = settings.optString("storeName", "").trim();
            String storeCity = settings.optString("storeCity", "").trim();
            if (storeName.isEmpty()) storeName = "toko kami";
            String cityPart = storeCity.isEmpty() ? "" : (" dari " + storeCity);

            String confirmationMsg = "Halo kak " + buyer + ", pembayaran pesanan " + code
                    + " telah kami terima dan terkonfirmasi lunas ya! Paket segera dikemas dan dikirim"
                    + cityPart + ". Terima kasih telah berbelanja di " + storeName + ".";
            db.insertMessage(threadId, buyer, channel, "out", confirmationMsg);
            ReplyForgeNotificationService.dispatchManualReply(threadId, buyer, confirmationMsg, channel);

            Toast.makeText(this, "Pesanan " + code + " lunas. Konfirmasi dikirim.", Toast.LENGTH_SHORT).show();
            UiMotion.setVisibilitySmooth(llRoot, llFloatingOrder, View.GONE);
            loadMessages(true);
        });

        btnCancelOrder.setOnClickListener(v -> {
            db.updateOrderStatus(orderId, "cancelled");
            Toast.makeText(this, "Pesanan " + code + " dibatalkan. Stok dikembalikan.", Toast.LENGTH_SHORT).show();
            UiMotion.setVisibilitySmooth(llRoot, llFloatingOrder, View.GONE);
            loadMessages(false);
        });
    }

    private void openAndReplyInShopee() {
        String draft = messageAdapter.getLatestDraftText();
        if (draft.isEmpty()) {
            JSONObject settings = db.getSettings();
            String city = settings.optString("storeCity", "").trim();
            String cityPart = city.isEmpty() ? "" : (" dari " + city);
            draft = "Halo kak! Produk ready stok siap kirim" + cityPart
                    + ". Silakan langsung checkout melalui keranjang Shopee ya kak!";
        }
        copyToClipboard("Balasan Shopee", draft);

        String shopeePkg = ChannelConnectionDetector.findInstalledShopeePackage(this);
        boolean launched = shopeePkg != null && ChannelConnectionDetector.launchPackage(this, shopeePkg);
        Toast.makeText(this,
                launched
                        ? "Draf disalin. Tempel di chat Shopee pembeli lalu kirim."
                        : "Aplikasi Shopee tidak terpasang. Draf tetap tersalin di clipboard.",
                Toast.LENGTH_LONG).show();
    }

    private void showShopeeCheckoutDialog() {
        JSONObject existing = db.getLatestShopeeOrderForThread(threadId, buyer);
        if (existing != null) {
            String st = existing.optString("status", "");
            if ("paid".equalsIgnoreCase(st) || "cancelled".equalsIgnoreCase(st)) {
                updateShopeeActionBar();
                Toast.makeText(this, "Checkout thread ini sudah tercatat (" + existing.optString("code", "-") + ").", Toast.LENGTH_LONG).show();
                return;
            }
        }

        JSONArray prods = db.listProducts();
        if (prods.length() == 0) {
            Toast.makeText(this, "Tambahkan produk di tab Stok terlebih dahulu.", Toast.LENGTH_SHORT).show();
            return;
        }

        List<JSONObject> productList = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < prods.length(); i++) {
            JSONObject p = prods.optJSONObject(i);
            if (p == null) continue;
            productList.add(p);
            labels.add(p.optString("name", "Produk")
                    + " · Rp" + String.format(Locale.GERMANY, "%,d", p.optInt("price", 0))
                    + " · stok " + p.optInt("stock", 0));
        }

        float density = getResources().getDisplayMetrics().density;
        int pad = (int) (18 * density);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, pad);

        TextView lblProduct = new TextView(this);
        lblProduct.setText("Produk yang dibeli di Shopee:");
        lblProduct.setTextSize(12);
        box.addView(lblProduct);

        Spinner spinner = new Spinner(this);
        spinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, labels));
        box.addView(spinner);

        TextView lblQty = new TextView(this);
        lblQty.setText("Jumlah unit (yang benar-benar dibayar):");
        lblQty.setTextSize(12);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (10 * density);
        lblQty.setLayoutParams(lp);
        box.addView(lblQty);

        EditText qtyInput = new EditText(this);
        qtyInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        qtyInput.setText("1");
        qtyInput.setSelection(1);
        box.addView(qtyInput);

        new AlertDialog.Builder(this)
                .setTitle("Konfirmasi Checkout Shopee")
                .setView(box)
                .setPositiveButton("Potong Stok Sekali", (dialog, which) -> {
                    int idx = Math.max(0, Math.min(spinner.getSelectedItemPosition(), productList.size() - 1));
                    JSONObject chosen = productList.get(idx);
                    String sku = chosen.optString("sku", "");
                    int unitPrice = chosen.optInt("price", 0);
                    int stock = chosen.optInt("stock", 0);
                    String unit = chosen.optString("unit", "pcs");

                    int qty = 1;
                    try {
                        qty = Integer.parseInt(qtyInput.getText().toString().trim());
                    } catch (Exception ignored) {}
                    if (qty <= 0) qty = 1;

                    if (qty > stock) {
                        Toast.makeText(this, "Stok tersisa " + stock + " " + unit + ". Tidak dipotong.", Toast.LENGTH_LONG).show();
                        return;
                    }

                    JSONObject order = db.insertOrder(buyer, "shopee", sku, qty, unitPrice, "paid",
                            "Checkout Shopee diverifikasi penjual", threadId);
                    if (order != null) {
                        db.insertMessage(threadId, buyer, "shopee", "out",
                                "Catatan sistem: pesanan " + qty + " " + unit + " "
                                        + chosen.optString("name", "produk")
                                        + " dicatat, stok fisik dikurangi -" + qty + ".");
                        db.setThreadPaused(threadId, buyer, "shopee", true);
                        Toast.makeText(this, "Tercatat " + order.optString("code", "") + " · stok -" + qty, Toast.LENGTH_LONG).show();
                    }
                    updateShopeeActionBar();
                    loadMessages(true);
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private boolean isShopeeOrderResolved() {
        if (isWhatsApp) return false;
        JSONObject order = db.getLatestShopeeOrderForThread(threadId, buyer);
        if (order == null) return false;
        String st = order.optString("status", "");
        return "paid".equalsIgnoreCase(st) || "cancelled".equalsIgnoreCase(st);
    }

    private void updateShopeeActionBar() {
        if (llShopeeCopilot == null || btnConfirmShopeeCheckout == null) return;
        if (isShopeeOrderResolved()) {
            btnConfirmShopeeCheckout.setEnabled(false);
            btnConfirmShopeeCheckout.setText("Tercatat");
            btnConfirmShopeeCheckout.setAlpha(0.6f);
        } else {
            btnConfirmShopeeCheckout.setEnabled(true);
            btnConfirmShopeeCheckout.setText("Potong Stok");
            btnConfirmShopeeCheckout.setAlpha(1f);
        }
    }

    private void copyToClipboard(String label, String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
        }
    }
}
