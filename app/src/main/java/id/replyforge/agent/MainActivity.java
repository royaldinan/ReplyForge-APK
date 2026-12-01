package id.replyforge.agent;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.chip.Chip;
import com.google.android.material.materialswitch.MaterialSwitch;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Main 4-Tab Application Shell for ReplyForge v7 (Standalone On-Device Personal Production).
 * - Honest real-time channel detector (Header Pill + Persistent Chat Banner + Bento Status Cards)
 * - Proper Android 13+ POST_NOTIFICATIONS runtime permission request
 * - Scoped Storage MediaStore.Downloads catalog template export
 */
public class MainActivity extends AppCompatActivity {

    private static final int REQ_POST_NOTIF = 2002;

    private ReplyForgeDb db;

    private TextView tvMainStoreName;
    private TextView tvMainStoreSub;
    private TextView tvHeaderStatusPill;
    private ImageButton btnHeaderGuide;
    private FrameLayout fragmentContainer;
    private BottomNavigationView bottomNav;

    private int currentTab = R.id.nav_chat;
    private String orderFilter = "all";
    private boolean requestedPostNotifOnce = false;

    private ThreadAdapter chatAdapter;
    private ProductAdapter stockAdapter;
    private OrderAdapter orderAdapter;

    private View activeConnectionDialogView;
    private AlertDialog activeConnectionDialog;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable autoRefresher = new Runnable() {
        @Override
        public void run() {
            refreshCurrentTab();
            handler.postDelayed(this, 3000L);
        }
    };

    private final ActivityResultLauncher<Intent> catalogFilePicker =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null && result.getData().getData() != null) {
                    importCatalogFromUri(result.getData().getData());
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        db = ReplyForgeDb.getInstance(this);

        if (!db.isOnboardingCompleted()) {
            startActivity(new Intent(this, OnboardingActivity.class));
            finish();
            return;
        }

        setContentView(R.layout.activity_main);

        tvMainStoreName = findViewById(R.id.tv_main_store_name);
        tvMainStoreSub = findViewById(R.id.tv_main_store_sub);
        tvHeaderStatusPill = findViewById(R.id.tv_header_status_pill);
        btnHeaderGuide = findViewById(R.id.btn_header_guide);
        fragmentContainer = findViewById(R.id.fragment_container);
        bottomNav = findViewById(R.id.bottom_navigation);

        UiMotion.attachPressScale(tvHeaderStatusPill);
        UiMotion.attachPressScale(btnHeaderGuide);

        tvHeaderStatusPill.setOnClickListener(v -> showConnectionGuideDialog());
        btnHeaderGuide.setOnClickListener(v -> showConnectionGuideDialog());

        bottomNav.setOnItemSelectedListener(item -> {
            int id = item.getItemId();
            if (id != currentTab || fragmentContainer.getChildCount() == 0) {
                currentTab = id;
                showTab(id, true);
            }
            return true;
        });

        updateHeader();
        showTab(R.id.nav_chat, false);
        ensureBackgroundServiceAndPermission();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateHeader();
        refreshCurrentTab();
        if (activeConnectionDialog != null && activeConnectionDialog.isShowing() && activeConnectionDialogView != null) {
            bindConnectionDialogState(activeConnectionDialogView);
        }
        if (ChannelConnectionDetector.isPostNotificationsGranted(this)) {
            ReplyForgeForegroundService.start(this);
        }
        handler.removeCallbacks(autoRefresher);
        handler.postDelayed(autoRefresher, 3000L);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(autoRefresher);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_POST_NOTIF) {
            if (ChannelConnectionDetector.isPostNotificationsGranted(this)) {
                ReplyForgeForegroundService.start(this);
            }
            updateHeader();
            refreshCurrentTab();
            if (activeConnectionDialog != null && activeConnectionDialog.isShowing() && activeConnectionDialogView != null) {
                bindConnectionDialogState(activeConnectionDialogView);
            }
        }
    }

    private void ensureBackgroundServiceAndPermission() {
        if (ChannelConnectionDetector.isPostNotificationsGranted(this)) {
            ReplyForgeForegroundService.start(this);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !requestedPostNotifOnce) {
            requestedPostNotifOnce = true;
            ActivityCompat.requestPermissions(
                    this,
                    new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    REQ_POST_NOTIF);
        }
    }

    private void updateHeader() {
        JSONObject settings = db.getSettings();
        String storeName = settings.optString("storeName", "").trim();
        String storeCity = settings.optString("storeCity", "").trim();
        String cutoff = settings.optString("cutoff", "16.00").trim();
        if (storeName.isEmpty()) storeName = "Toko Saya";
        if (cutoff.isEmpty()) cutoff = "16.00";

        tvMainStoreName.setText(storeName);
        tvMainStoreSub.setText(storeCity.isEmpty()
                ? ("Cutoff " + cutoff)
                : (storeCity + " · Cutoff " + cutoff));

        ChannelConnectionDetector.OverallStatus overall = ChannelConnectionDetector.getOverallStatus(this, db);
        tvHeaderStatusPill.setText(overall.headerPillText);
        if (overall.level == ChannelConnectionDetector.OverallLevel.READY) {
            tvHeaderStatusPill.setBackground(ContextCompat.getDrawable(this, R.drawable.bg_pill_connected));
            tvHeaderStatusPill.setTextColor(ContextCompat.getColor(this, R.color.status_connected));
        } else if (overall.level == ChannelConnectionDetector.OverallLevel.ERROR) {
            tvHeaderStatusPill.setBackground(ContextCompat.getDrawable(this, R.drawable.bg_pill_error));
            tvHeaderStatusPill.setTextColor(ContextCompat.getColor(this, R.color.status_error));
        } else {
            tvHeaderStatusPill.setBackground(ContextCompat.getDrawable(this, R.drawable.bg_pill_waiting));
            tvHeaderStatusPill.setTextColor(ContextCompat.getColor(this, R.color.status_waiting));
        }
    }

    private void showTab(int tabId, boolean animate) {
        fragmentContainer.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);
        View v;

        if (tabId == R.id.nav_chat) {
            v = inflater.inflate(R.layout.fragment_chat, fragmentContainer, false);
            setupChatView(v);
        } else if (tabId == R.id.nav_stock) {
            v = inflater.inflate(R.layout.fragment_stock, fragmentContainer, false);
            setupStockView(v);
        } else if (tabId == R.id.nav_orders) {
            v = inflater.inflate(R.layout.fragment_orders, fragmentContainer, false);
            setupOrdersView(v);
        } else {
            v = inflater.inflate(R.layout.fragment_settings, fragmentContainer, false);
            setupSettingsView(v);
        }

        fragmentContainer.addView(v);
        if (animate) {
            UiMotion.animateTabEnter(v);
        }
    }

    private void refreshCurrentTab() {
        updateHeader();
        if (fragmentContainer.getChildCount() == 0) return;
        View currentView = fragmentContainer.getChildAt(0);
        if (currentTab == R.id.nav_chat) {
            refreshChatData(currentView);
        } else if (currentTab == R.id.nav_stock) {
            refreshStockData(currentView);
        } else if (currentTab == R.id.nav_orders) {
            refreshOrdersData(currentView);
        } else if (currentTab == R.id.nav_settings) {
            refreshSettingsChannelStatus(currentView);
        }
    }

    private void setupChatView(View v) {
        View banner = v.findViewById(R.id.layout_connection_banner);
        View cardWa = v.findViewById(R.id.card_status_wa);
        View cardShopee = v.findViewById(R.id.card_status_shopee);
        Button btnEmptyCheck = v.findViewById(R.id.btn_empty_check_connection);
        RecyclerView rvThreads = v.findViewById(R.id.rv_threads);

        UiMotion.attachPressScale(banner);
        UiMotion.attachPressScale(cardWa);
        UiMotion.attachPressScale(cardShopee);
        UiMotion.attachPressScale(btnEmptyCheck);

        View.OnClickListener openChecklist = view -> showConnectionGuideDialog();
        banner.setOnClickListener(openChecklist);
        cardWa.setOnClickListener(openChecklist);
        cardShopee.setOnClickListener(openChecklist);
        btnEmptyCheck.setOnClickListener(openChecklist);

        rvThreads.setLayoutManager(new LinearLayoutManager(this));
        chatAdapter = new ThreadAdapter(new JSONArray(), this::openChatDetail);
        rvThreads.setAdapter(chatAdapter);

        refreshChatData(v);
    }

    private void refreshChatData(View v) {
        ViewGroup chatRoot = v.findViewById(R.id.ll_chat_root);
        View banner = v.findViewById(R.id.layout_connection_banner);
        ImageView ivBannerIcon = v.findViewById(R.id.iv_banner_icon);
        TextView tvBannerTitle = v.findViewById(R.id.tv_banner_title);
        TextView tvBannerDesc = v.findViewById(R.id.tv_banner_desc);
        TextView tvBentoCount = v.findViewById(R.id.tv_bento_chat_count);
        TextView tvBentoSub = v.findViewById(R.id.tv_bento_chat_sub);
        TextView tvWaStatus = v.findViewById(R.id.tv_bento_wa_status);
        TextView tvShopeeStatus = v.findViewById(R.id.tv_bento_shopee_status);
        TextView tvHintPill = v.findViewById(R.id.tv_chat_hint_pill);
        RecyclerView rvThreads = v.findViewById(R.id.rv_threads);
        View emptyChat = v.findViewById(R.id.layout_empty_chat);

        ChannelConnectionDetector.OverallStatus overall = ChannelConnectionDetector.getOverallStatus(this, db);
        if (overall.showBanner) {
            tvBannerTitle.setText(overall.bannerTitle);
            tvBannerDesc.setText(overall.bannerDesc);
            if (overall.level == ChannelConnectionDetector.OverallLevel.ERROR) {
                banner.setBackground(ContextCompat.getDrawable(this, R.drawable.bg_banner_error));
                tvBannerTitle.setTextColor(ContextCompat.getColor(this, R.color.status_error));
                ivBannerIcon.setImageResource(R.drawable.ic_warning);
                ivBannerIcon.setColorFilter(ContextCompat.getColor(this, R.color.status_error));
            } else {
                banner.setBackground(ContextCompat.getDrawable(this, R.drawable.bg_banner_waiting));
                tvBannerTitle.setTextColor(ContextCompat.getColor(this, R.color.status_waiting));
                ivBannerIcon.setImageResource(R.drawable.ic_help_outline);
                ivBannerIcon.setColorFilter(ContextCompat.getColor(this, R.color.status_waiting));
            }
            UiMotion.setVisibilitySmooth(chatRoot, banner, View.VISIBLE);
        } else {
            UiMotion.setVisibilitySmooth(chatRoot, banner, View.GONE);
        }

        JSONObject stats = db.getTodayStats();
        int activeThreads = stats.optInt("activeThreads", 0);
        int todayOrders = stats.optInt("todayOrders", 0);
        UiMotion.setTextWithRoll(tvBentoCount, String.valueOf(activeThreads));
        tvBentoSub.setText("Percakapan aktif · " + todayOrders + " order hari ini");

        ChannelConnectionDetector.ChannelStatus wa = ChannelConnectionDetector.getWhatsAppStatus(this, db);
        ChannelConnectionDetector.ChannelStatus shopee = ChannelConnectionDetector.getShopeeStatus(this, db);
        applyMiniChannelText(tvWaStatus, wa);
        applyMiniChannelText(tvShopeeStatus, shopee);

        String mode = db.getSettings().optString("mode", "autopilot");
        tvHintPill.setText("autopilot".equalsIgnoreCase(mode) ? "Autopilot Aktif" : "Mode Draf");

        JSONArray threads = db.listThreads();
        if (chatAdapter != null) {
            chatAdapter.submitList(threads);
        }
        boolean isEmpty = threads.length() == 0;
        emptyChat.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        rvThreads.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
    }

    private void applyMiniChannelText(TextView tv, ChannelConnectionDetector.ChannelStatus st) {
        tv.setText(st.shortLabel);
        switch (st.state) {
            case CONNECTED_ACTIVE:
                tv.setTextColor(ContextCompat.getColor(this, R.color.status_connected));
                break;
            case WAITING_SIGNAL:
                tv.setTextColor(ContextCompat.getColor(this, R.color.status_waiting));
                break;
            case DISABLED_BY_USER:
                tv.setTextColor(ContextCompat.getColor(this, R.color.status_neutral));
                break;
            default:
                tv.setTextColor(ContextCompat.getColor(this, R.color.status_error));
                break;
        }
    }

    private void openChatDetail(String threadId, String buyer, String channel) {
        Intent intent = new Intent(this, ChatDetailActivity.class);
        intent.putExtra("thread_id", threadId);
        intent.putExtra("buyer", buyer);
        intent.putExtra("channel", channel);
        startActivity(intent);
        overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left);
    }

    private void setupStockView(View v) {
        Button btnAdd = v.findViewById(R.id.btn_add_product);
        EditText etQuick = v.findViewById(R.id.et_quick_command);
        ImageButton btnQuickSend = v.findViewById(R.id.btn_quick_send);
        Button btnImport = v.findViewById(R.id.btn_import_csv);
        Button btnTemplate = v.findViewById(R.id.btn_download_template);
        RecyclerView rvProducts = v.findViewById(R.id.rv_products);

        UiMotion.attachPressScale(btnAdd);
        UiMotion.attachPressScale(btnQuickSend);
        UiMotion.attachPressScale(btnImport);
        UiMotion.attachPressScale(btnTemplate);

        btnAdd.setOnClickListener(view -> showProductDialog(null));

        btnQuickSend.setOnClickListener(view -> {
            String input = etQuick.getText().toString().trim();
            if (input.isEmpty()) return;
            QuickCommandParser.Result result = QuickCommandParser.execute(db, input);
            if (QuickCommandParser.ACTION_NEED_CHOICE.equals(result.action)
                    && result.candidates != null && !result.candidates.isEmpty()) {
                showQuickCommandCandidates(input, result, etQuick);
            } else {
                Toast.makeText(this, result.message, Toast.LENGTH_LONG).show();
                if (result.ok) {
                    etQuick.setText("");
                    refreshStockData(v);
                }
            }
        });

        btnImport.setOnClickListener(view -> {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            pick.setType("*/*");
            pick.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    "text/csv",
                    "text/comma-separated-values",
                    "application/csv",
                    "text/plain"
            });
            catalogFilePicker.launch(pick);
        });

        btnTemplate.setOnClickListener(view -> exportCatalogTemplate());

        rvProducts.setLayoutManager(new LinearLayoutManager(this));
        stockAdapter = new ProductAdapter(new JSONArray(), new ProductAdapter.OnProductActionListener() {
            @Override
            public void onAdjustStock(String sku, int delta) {
                db.adjustStock(sku, delta);
                refreshStockData(v);
            }

            @Override
            public void onEditProduct(JSONObject product) {
                showProductDialog(product);
            }
        });
        rvProducts.setAdapter(stockAdapter);

        refreshStockData(v);
    }

    private void refreshStockData(View v) {
        TextView tvSummary = v.findViewById(R.id.tv_stock_summary);
        RecyclerView rvProducts = v.findViewById(R.id.rv_products);
        View emptyStock = v.findViewById(R.id.layout_empty_stock);

        JSONArray products = db.listProducts();
        int totalUnits = 0;
        for (int i = 0; i < products.length(); i++) {
            JSONObject p = products.optJSONObject(i);
            if (p != null) totalUnits += p.optInt("stock", 0);
        }

        tvSummary.setText(products.length() + " produk aktif · total " + totalUnits + " unit");
        if (stockAdapter != null) {
            stockAdapter.submitList(products);
        }

        boolean isEmpty = products.length() == 0;
        emptyStock.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        rvProducts.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
    }

    private void showQuickCommandCandidates(String input, QuickCommandParser.Result result, EditText etQuick) {
        List<String> skus = result.candidates;
        String[] labels = new String[skus.size()];
        for (int i = 0; i < skus.size(); i++) {
            JSONObject p = db.getProductBySku(skus.get(i));
            labels[i] = p != null
                    ? (p.optString("name", skus.get(i)) + " (" + skus.get(i) + ") · stok " + p.optInt("stock", 0))
                    : skus.get(i);
        }

        new AlertDialog.Builder(this)
                .setTitle("Pilih Produk")
                .setItems(labels, (dialog, which) -> {
                    QuickCommandParser.Result applied = QuickCommandParser.executeWithSku(db, input, skus.get(which));
                    Toast.makeText(this, applied.message, Toast.LENGTH_LONG).show();
                    if (applied.ok) {
                        etQuick.setText("");
                        refreshCurrentTab();
                    }
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void showProductDialog(JSONObject existing) {
        View dView = LayoutInflater.from(this).inflate(R.layout.dialog_add_product, null);
        TextView tvTitle = dView.findViewById(R.id.tv_dialog_product_title);
        EditText etSku = dView.findViewById(R.id.et_new_sku);
        EditText etName = dView.findViewById(R.id.et_new_name);
        EditText etPrice = dView.findViewById(R.id.et_new_price);
        EditText etHpp = dView.findViewById(R.id.et_new_hpp);
        EditText etStock = dView.findViewById(R.id.et_new_stock);
        EditText etUnit = dView.findViewById(R.id.et_new_unit);
        Button btnCancel = dView.findViewById(R.id.btn_cancel_add);
        Button btnConfirm = dView.findViewById(R.id.btn_confirm_add);
        Button btnDelete = dView.findViewById(R.id.btn_delete_product);

        boolean isEdit = existing != null;
        String oldSku = isEdit ? existing.optString("sku", "") : "";

        if (isEdit) {
            tvTitle.setText("Ubah Detail Produk");
            btnConfirm.setText("Simpan Perubahan");
            etSku.setText(oldSku);
            etName.setText(existing.optString("name", ""));
            etPrice.setText(String.valueOf(existing.optInt("price", 0)));
            etHpp.setText(String.valueOf(existing.optInt("hpp", 0)));
            etStock.setText(String.valueOf(existing.optInt("stock", 0)));
            etUnit.setText(existing.optString("unit", "pcs"));
            btnDelete.setVisibility(View.VISIBLE);
        } else {
            tvTitle.setText("Tambah Produk Baru");
            btnConfirm.setText("Simpan Produk");
            btnDelete.setVisibility(View.GONE);
        }

        AlertDialog dialog = new AlertDialog.Builder(this).setView(dView).create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        }

        btnCancel.setOnClickListener(v -> dialog.dismiss());
        btnConfirm.setOnClickListener(v -> {
            String name = etName.getText().toString().trim();
            if (name.isEmpty()) {
                etName.setError("Nama produk wajib diisi");
                etName.requestFocus();
                return;
            }
            String sku = etSku.getText().toString().trim();
            if (sku.isEmpty()) {
                sku = "PRD-" + (System.currentTimeMillis() % 10000);
            }
            int price = parseIntSafe(etPrice.getText().toString());
            int hpp = parseIntSafe(etHpp.getText().toString());
            int stock = parseIntSafe(etStock.getText().toString());
            String unit = etUnit.getText().toString().trim();
            if (unit.isEmpty()) unit = "pcs";

            if (isEdit) {
                db.updateProduct(oldSku, sku, name, price, hpp, stock, unit);
                Toast.makeText(this, "Produk " + name + " diperbarui.", Toast.LENGTH_SHORT).show();
            } else {
                db.addProduct(sku, name, price, hpp, stock, unit);
                Toast.makeText(this, "Produk " + name + " ditambahkan.", Toast.LENGTH_SHORT).show();
            }
            dialog.dismiss();
            refreshCurrentTab();
        });

        btnDelete.setOnClickListener(v -> {
            new AlertDialog.Builder(this)
                    .setTitle("Hapus Produk?")
                    .setMessage("Produk " + existing.optString("name", oldSku) + " akan dihapus dari katalog.")
                    .setPositiveButton("Hapus", (d2, w) -> {
                        db.deleteProduct(oldSku);
                        Toast.makeText(this, "Produk dihapus.", Toast.LENGTH_SHORT).show();
                        dialog.dismiss();
                        refreshCurrentTab();
                    })
                    .setNegativeButton("Batal", null)
                    .show();
        });

        dialog.show();
    }

    private void importCatalogFromUri(Uri uri) {
        try {
            String csvData = XlsxImporter.readToCsv(this, uri);
            int imported = db.importProductsFromCsv(csvData);
            if (imported > 0) {
                Toast.makeText(this, "Berhasil mengimpor " + imported + " produk ke katalog.", Toast.LENGTH_LONG).show();
                refreshCurrentTab();
            } else {
                Toast.makeText(this, "Tidak ada baris produk yang terbaca. Pastikan format sesuai template.", Toast.LENGTH_LONG).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "Gagal membaca file: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void exportCatalogTemplate() {
        String fileName = "template-katalog-replyforge.xlsx";
        try (InputStream in = getAssets().open("template-katalog-toko.xlsx")) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentResolver resolver = getContentResolver();
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                values.put(MediaStore.Downloads.MIME_TYPE,
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
                values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);

                Uri itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (itemUri == null) {
                    Toast.makeText(this, "Gagal membuat file di folder Download.", Toast.LENGTH_LONG).show();
                    return;
                }
                try (OutputStream out = resolver.openOutputStream(itemUri)) {
                    if (out == null) {
                        Toast.makeText(this, "Gagal menulis file ke folder Download.", Toast.LENGTH_LONG).show();
                        return;
                    }
                    copyStream(in, out);
                }
                Toast.makeText(this, "Template disimpan di folder Download/" + fileName, Toast.LENGTH_LONG).show();
            } else {
                File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                if (dir != null && !dir.exists()) {
                    dir.mkdirs();
                }
                File outFile = new File(dir, fileName);
                try (OutputStream out = new FileOutputStream(outFile)) {
                    copyStream(in, out);
                }
                Toast.makeText(this, "Template disimpan di Download/" + fileName, Toast.LENGTH_LONG).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "Gagal mengunduh template: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private static void copyStream(InputStream in, OutputStream out) throws Exception {
        byte[] buf = new byte[4096];
        int len;
        while ((len = in.read(buf)) > 0) {
            out.write(buf, 0, len);
        }
        out.flush();
    }

    private void setupOrdersView(View v) {
        Chip chipAll = v.findViewById(R.id.btn_filter_all);
        Chip chipPending = v.findViewById(R.id.btn_filter_pending);
        Chip chipPaid = v.findViewById(R.id.btn_filter_paid);
        Chip chipCancelled = v.findViewById(R.id.btn_filter_cancelled);
        Chip chipShopeeLeads = v.findViewById(R.id.btn_filter_shopee_leads);
        RecyclerView rvOrders = v.findViewById(R.id.rv_orders);

        View.OnClickListener filterClick = view -> {
            int id = view.getId();
            if (id == R.id.btn_filter_all) orderFilter = "all";
            else if (id == R.id.btn_filter_pending) orderFilter = "reserved";
            else if (id == R.id.btn_filter_paid) orderFilter = "paid";
            else if (id == R.id.btn_filter_cancelled) orderFilter = "cancelled";
            else if (id == R.id.btn_filter_shopee_leads) orderFilter = "shopee_leads";
            refreshOrdersData(v);
        };

        chipAll.setOnClickListener(filterClick);
        chipPending.setOnClickListener(filterClick);
        chipPaid.setOnClickListener(filterClick);
        chipCancelled.setOnClickListener(filterClick);
        chipShopeeLeads.setOnClickListener(filterClick);

        rvOrders.setLayoutManager(new LinearLayoutManager(this));
        orderAdapter = new OrderAdapter(new JSONArray(), new OrderAdapter.OnOrderActionListener() {
            @Override
            public void onConfirmPaid(int orderId) {
                confirmWhatsAppOrderPaid(orderId);
                refreshOrdersData(v);
            }

            @Override
            public void onCancelOrder(int orderId) {
                JSONObject updated = db.updateOrderStatus(orderId, "cancelled");
                String code = updated != null ? updated.optString("code", "") : "";
                Toast.makeText(MainActivity.this, "Pesanan " + code + " dibatalkan. Stok dikembalikan.", Toast.LENGTH_SHORT).show();
                refreshOrdersData(v);
            }

            @Override
            public void onShopeeLeadCheckout(JSONObject leadObj) {
                showShopeeLeadCheckoutDialog(leadObj, v);
            }

            @Override
            public void onOpenOrderChat(JSONObject orderObj) {
                String tId = orderObj.optString("thread_id", "");
                String buyer = orderObj.optString("buyer", "Pembeli");
                String channel = orderObj.optString("channel", "shopee");
                if (tId.isEmpty()) tId = channel + ":" + buyer;
                openChatDetail(tId, buyer, channel);
            }
        });
        rvOrders.setAdapter(orderAdapter);

        refreshOrdersData(v);
    }

    private void confirmWhatsAppOrderPaid(int orderId) {
        JSONObject order = db.getOrderById(orderId);
        if (order == null) return;
        db.updateOrderStatus(orderId, "paid");

        String code = order.optString("code", "");
        String buyer = order.optString("buyer", "Pembeli");
        String channel = order.optString("channel", "whatsapp");
        String threadId = order.optString("thread_id", "");
        if (threadId.isEmpty()) threadId = channel + ":" + buyer;

        JSONObject settings = db.getSettings();
        String storeName = settings.optString("storeName", "").trim();
        String storeCity = settings.optString("storeCity", "").trim();
        if (storeName.isEmpty()) storeName = "toko kami";
        String cityPart = storeCity.isEmpty() ? "" : (" dari " + storeCity);

        String confirmationMsg = "Halo kak " + buyer + ", pembayaran pesanan " + code
                + " sudah kami terima dan terkonfirmasi lunas ya! Paket segera kami kemas dan kirim"
                + cityPart + ". Terima kasih telah berbelanja di " + storeName + ".";

        db.insertMessage(threadId, buyer, channel, "out", confirmationMsg);
        if ("whatsapp".equalsIgnoreCase(channel)) {
            ReplyForgeNotificationService.dispatchManualReply(threadId, buyer, confirmationMsg, channel);
        }
        Toast.makeText(this, "Pesanan " + code + " lunas. Konfirmasi dicatat.", Toast.LENGTH_SHORT).show();
    }

    private void showShopeeLeadCheckoutDialog(JSONObject leadObj, View tabView) {
        String threadId = leadObj.optString("thread_id", "");
        String buyer = leadObj.optString("buyer", "Pembeli");

        JSONObject existing = db.getLatestShopeeOrderForThread(threadId, buyer);
        if (existing != null) {
            String st = existing.optString("status", "");
            if ("paid".equalsIgnoreCase(st) || "cancelled".equalsIgnoreCase(st)) {
                Toast.makeText(this, "Checkout Shopee untuk " + buyer + " sudah tercatat (" + existing.optString("code", "-") + ").", Toast.LENGTH_LONG).show();
                refreshOrdersData(tabView);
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
        lblProduct.setText("Produk yang dibeli di Shopee oleh " + buyer + ":");
        lblProduct.setTextSize(12);
        box.addView(lblProduct);

        Spinner spinner = new Spinner(this);
        spinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, labels));
        box.addView(spinner);

        TextView lblQty = new TextView(this);
        lblQty.setText("Jumlah unit yang dibayar:");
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
                .setPositiveButton("Potong Stok", (dialog, which) -> {
                    int idx = Math.max(0, Math.min(spinner.getSelectedItemPosition(), productList.size() - 1));
                    JSONObject chosen = productList.get(idx);
                    String sku = chosen.optString("sku", "");
                    int unitPrice = chosen.optInt("price", 0);
                    int stock = chosen.optInt("stock", 0);
                    String unit = chosen.optString("unit", "pcs");

                    int qty = Math.max(1, parseIntSafe(qtyInput.getText().toString()));
                    if (qty > stock) {
                        Toast.makeText(this, "Stok tersisa " + stock + " " + unit + ". Tidak dipotong.", Toast.LENGTH_LONG).show();
                        return;
                    }

                    JSONObject order = db.insertOrder(buyer, "shopee", sku, qty, unitPrice, "paid",
                            "Checkout Shopee diverifikasi penjual", threadId);
                    if (order != null) {
                        db.insertMessage(threadId, buyer, "shopee", "out",
                                "Catatan sistem: checkout Shopee " + qty + " " + unit + " "
                                        + chosen.optString("name", "produk") + " dicatat, stok fisik dikurangi -" + qty + ".");
                        db.setThreadPaused(threadId, buyer, "shopee", true);
                        Toast.makeText(this, "Checkout tercatat (" + order.optString("code", "") + ") · stok -" + qty, Toast.LENGTH_LONG).show();
                    }
                    refreshOrdersData(tabView);
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void refreshOrdersData(View v) {
        Chip chipAll = v.findViewById(R.id.btn_filter_all);
        Chip chipPending = v.findViewById(R.id.btn_filter_pending);
        Chip chipPaid = v.findViewById(R.id.btn_filter_paid);
        Chip chipCancelled = v.findViewById(R.id.btn_filter_cancelled);
        Chip chipShopeeLeads = v.findViewById(R.id.btn_filter_shopee_leads);
        RecyclerView rvOrders = v.findViewById(R.id.rv_orders);
        View emptyOrders = v.findViewById(R.id.layout_empty_orders);

        chipAll.setChecked("all".equals(orderFilter));
        chipPending.setChecked("reserved".equals(orderFilter));
        chipPaid.setChecked("paid".equals(orderFilter));
        chipCancelled.setChecked("cancelled".equals(orderFilter));
        chipShopeeLeads.setChecked("shopee_leads".equals(orderFilter));

        JSONArray filtered = new JSONArray();
        if ("shopee_leads".equals(orderFilter)) {
            JSONArray threads = db.listThreads();
            for (int i = 0; i < threads.length(); i++) {
                JSONObject t = threads.optJSONObject(i);
                if (t == null || !"shopee".equalsIgnoreCase(t.optString("channel", ""))) continue;
                String tId = t.optString("id", "");
                String buyer = t.optString("buyer", "Pembeli");
                JSONObject existing = db.getLatestShopeeOrderForThread(tId, buyer);
                if (existing != null) {
                    String st = existing.optString("status", "");
                    if ("paid".equalsIgnoreCase(st) || "cancelled".equalsIgnoreCase(st)) continue;
                }
                try {
                    JSONObject lead = new JSONObject();
                    lead.put("id", 0);
                    lead.put("code", "SHOPEE LEAD");
                    lead.put("buyer", buyer);
                    lead.put("channel", "shopee");
                    lead.put("thread_id", tId);
                    lead.put("total", 0);
                    lead.put("status", "lead");
                    lead.put("address_note", t.optString("last_message", "Pertanyaan pembeli Shopee"));
                    filtered.put(lead);
                } catch (Exception ignored) {}
            }
        } else {
            JSONArray allOrders = db.listOrders();
            for (int i = 0; i < allOrders.length(); i++) {
                JSONObject o = allOrders.optJSONObject(i);
                if (o == null) continue;
                String status = o.optString("status", "reserved");
                if ("all".equals(orderFilter) || orderFilter.equalsIgnoreCase(status)) {
                    filtered.put(o);
                }
            }
        }

        if (orderAdapter != null) {
            orderAdapter.submitList(filtered);
        }
        boolean isEmpty = filtered.length() == 0;
        emptyOrders.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        rvOrders.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
    }

    private void setupSettingsView(View v) {
        MaterialSwitch switchWa = v.findViewById(R.id.switch_use_wa);
        MaterialSwitch switchShopee = v.findViewById(R.id.switch_use_shopee);
        View rowConnection = v.findViewById(R.id.row_open_connection_sheet);

        EditText etStoreName = v.findViewById(R.id.et_set_store_name);
        EditText etCity = v.findViewById(R.id.et_set_city);
        EditText etCutoff = v.findViewById(R.id.et_set_cutoff);
        EditText etShopeeHandle = v.findViewById(R.id.et_set_shopee_handle);
        EditText etBank = v.findViewById(R.id.et_set_bank_account);
        EditText etModel = v.findViewById(R.id.et_set_ai_model);
        EditText etApiKey = v.findViewById(R.id.et_set_api_key);
        Button btnSave = v.findViewById(R.id.btn_save_settings);

        View rowTutorial = v.findViewById(R.id.row_show_tutorial);
        View rowRerunOnboarding = v.findViewById(R.id.row_rerun_onboarding);
        View rowResetHistory = v.findViewById(R.id.row_reset_history);

        UiMotion.attachPressScale(btnSave);

        JSONObject settings = db.getSettings();
        switchWa.setChecked(!"0".equals(settings.optString("use_whatsapp", "1")));
        switchShopee.setChecked(!"0".equals(settings.optString("use_shopee", "1")));

        etStoreName.setText(settings.optString("storeName", ""));
        etCity.setText(settings.optString("storeCity", ""));
        etCutoff.setText(settings.optString("cutoff", "16.00"));
        etShopeeHandle.setText(settings.optString("shopeeHandle", ""));
        etBank.setText(settings.optString("bankAccount", ""));
        etModel.setText(settings.optString("model", "gemini-2.5-flash"));
        etApiKey.setText(settings.optString("apiKey", ""));

        switchWa.setOnCheckedChangeListener((buttonView, isChecked) -> {
            db.setSetting("use_whatsapp", isChecked ? "1" : "0");
            refreshSettingsChannelStatus(v);
            updateHeader();
        });

        switchShopee.setOnCheckedChangeListener((buttonView, isChecked) -> {
            db.setSetting("use_shopee", isChecked ? "1" : "0");
            refreshSettingsChannelStatus(v);
            updateHeader();
        });

        rowConnection.setOnClickListener(view -> showConnectionGuideDialog());

        btnSave.setOnClickListener(view -> {
            String name = etStoreName.getText().toString().trim();
            String city = etCity.getText().toString().trim();
            String cutoff = etCutoff.getText().toString().trim();
            String handle = etShopeeHandle.getText().toString().trim();
            String bank = etBank.getText().toString().trim();
            String model = etModel.getText().toString().trim();
            String apiKey = etApiKey.getText().toString().trim();

            if (name.isEmpty()) {
                etStoreName.setError("Nama toko tidak boleh kosong");
                etStoreName.requestFocus();
                return;
            }
            if (city.isEmpty()) {
                etCity.setError("Kota asal pengiriman wajib diisi");
                etCity.requestFocus();
                return;
            }
            if (cutoff.isEmpty()) cutoff = "16.00";
            if (model.isEmpty()) model = "gemini-2.5-flash";

            db.setSetting("storeName", name);
            db.setSetting("storeCity", city);
            db.setSetting("cutoff", cutoff);
            db.setSetting("shopeeHandle", handle);
            db.setSetting("bankAccount", bank);
            db.setSetting("model", model);
            db.setSetting("apiKey", apiKey);

            updateHeader();
            Toast.makeText(this, "Perubahan profil toko tersimpan.", Toast.LENGTH_SHORT).show();
        });

        rowTutorial.setOnClickListener(view -> showTutorialDialog());

        rowRerunOnboarding.setOnClickListener(view -> {
            Intent intent = new Intent(this, OnboardingActivity.class);
            intent.putExtra("force_rerun", true);
            startActivity(intent);
        });

        rowResetHistory.setOnClickListener(view -> {
            new AlertDialog.Builder(this)
                    .setTitle("Hapus Riwayat Chat & Pesanan?")
                    .setMessage("Semua percakapan, pesanan, dan peringatan akan dihapus bersih. Katalog produk dan profil toko Anda tetap aman.")
                    .setPositiveButton("Hapus Bersih", (dialog, which) -> {
                        db.clearChatAndOrderHistory();
                        Toast.makeText(this, "Riwayat chat dan pesanan berhasil dibersihkan.", Toast.LENGTH_SHORT).show();
                        updateHeader();
                    })
                    .setNegativeButton("Batal", null)
                    .show();
        });

        refreshSettingsChannelStatus(v);
    }

    private void refreshSettingsChannelStatus(View v) {
        TextView tvWa = v.findViewById(R.id.tv_set_wa_status);
        TextView tvShopee = v.findViewById(R.id.tv_set_shopee_status);
        if (tvWa == null || tvShopee == null) return;

        ChannelConnectionDetector.ChannelStatus wa = ChannelConnectionDetector.getWhatsAppStatus(this, db);
        ChannelConnectionDetector.ChannelStatus shopee = ChannelConnectionDetector.getShopeeStatus(this, db);
        tvWa.setText(wa.shortLabel + " · " + wa.detail);
        tvShopee.setText(shopee.shortLabel + " · " + shopee.detail);
    }

    private void showConnectionGuideDialog() {
        View dView = LayoutInflater.from(this).inflate(R.layout.dialog_connection_guide, null);
        activeConnectionDialogView = dView;

        AlertDialog dialog = new AlertDialog.Builder(this).setView(dView).create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        }
        activeConnectionDialog = dialog;

        Button btnListener = dView.findViewById(R.id.btn_cg_listener);
        Button btnPostNotif = dView.findViewById(R.id.btn_cg_post_notif);
        Button btnOpenWa = dView.findViewById(R.id.btn_cg_open_wa);
        Button btnOpenShopee = dView.findViewById(R.id.btn_cg_open_shopee);
        Button btnTutorial = dView.findViewById(R.id.btn_cg_tutorial);
        Button btnClose = dView.findViewById(R.id.btn_cg_close);

        btnListener.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            } catch (Exception e) {
                Toast.makeText(this, "Buka Pengaturan HP > Akses Notifikasi.", Toast.LENGTH_LONG).show();
            }
        });

        btnPostNotif.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ActivityCompat.requestPermissions(
                        this,
                        new String[]{Manifest.permission.POST_NOTIFICATIONS},
                        REQ_POST_NOTIF);
            }
        });

        btnOpenWa.setOnClickListener(v -> {
            if (!ChannelConnectionDetector.launchPackage(this, ChannelConnectionDetector.PKG_WA_BUSINESS)) {
                Toast.makeText(this, "WhatsApp Business belum terpasang di HP ini.", Toast.LENGTH_SHORT).show();
            }
        });

        btnOpenShopee.setOnClickListener(v -> {
            String pkg = ChannelConnectionDetector.findInstalledShopeePackage(this);
            if (pkg == null || !ChannelConnectionDetector.launchPackage(this, pkg)) {
                Toast.makeText(this, "Aplikasi Shopee / Shopee Seller belum terpasang di HP ini.", Toast.LENGTH_SHORT).show();
            }
        });

        btnTutorial.setOnClickListener(v -> {
            dialog.dismiss();
            showTutorialDialog();
        });

        btnClose.setOnClickListener(v -> dialog.dismiss());

        bindConnectionDialogState(dView);
        dialog.show();
    }

    private void bindConnectionDialogState(View dView) {
        TextView tvListenerBadge = dView.findViewById(R.id.tv_cg_listener_badge);
        Button btnListener = dView.findViewById(R.id.btn_cg_listener);
        Button btnPostNotif = dView.findViewById(R.id.btn_cg_post_notif);
        TextView tvWaBadge = dView.findViewById(R.id.tv_cg_wa_badge);
        TextView tvWaDetail = dView.findViewById(R.id.tv_cg_wa_detail);
        Button btnOpenWa = dView.findViewById(R.id.btn_cg_open_wa);
        TextView tvShopeeBadge = dView.findViewById(R.id.tv_cg_shopee_badge);
        TextView tvShopeeDetail = dView.findViewById(R.id.tv_cg_shopee_detail);
        Button btnOpenShopee = dView.findViewById(R.id.btn_cg_open_shopee);

        boolean listenerOn = ChannelConnectionDetector.isNotificationListenerEnabled(this);
        if (listenerOn) {
            tvListenerBadge.setText("Aktif");
            tvListenerBadge.setBackground(ContextCompat.getDrawable(this, R.drawable.bg_pill_connected));
            tvListenerBadge.setTextColor(ContextCompat.getColor(this, R.color.status_connected));
            btnListener.setText("Kelola Akses Notifikasi");
        } else {
            tvListenerBadge.setText("Belum Aktif");
            tvListenerBadge.setBackground(ContextCompat.getDrawable(this, R.drawable.bg_pill_error));
            tvListenerBadge.setTextColor(ContextCompat.getColor(this, R.color.status_error));
            btnListener.setText("Buka Pengaturan Akses Notifikasi");
        }

        boolean postNotifOn = ChannelConnectionDetector.isPostNotificationsGranted(this);
        btnPostNotif.setVisibility(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !postNotifOn
                ? View.VISIBLE : View.GONE);

        ChannelConnectionDetector.ChannelStatus wa = ChannelConnectionDetector.getWhatsAppStatus(this, db);
        applyDialogChannelBadge(wa, tvWaBadge, tvWaDetail, btnOpenWa);

        ChannelConnectionDetector.ChannelStatus shopee = ChannelConnectionDetector.getShopeeStatus(this, db);
        applyDialogChannelBadge(shopee, tvShopeeBadge, tvShopeeDetail, btnOpenShopee);
    }

    private void applyDialogChannelBadge(ChannelConnectionDetector.ChannelStatus st,
                                         TextView badge, TextView detail, Button openBtn) {
        badge.setText(st.shortLabel);
        detail.setText(st.detail);
        int bgRes;
        int colorRes;
        switch (st.state) {
            case CONNECTED_ACTIVE:
                bgRes = R.drawable.bg_pill_connected;
                colorRes = R.color.status_connected;
                break;
            case WAITING_SIGNAL:
                bgRes = R.drawable.bg_pill_waiting;
                colorRes = R.color.status_waiting;
                break;
            case DISABLED_BY_USER:
                bgRes = R.drawable.bg_pill_neutral;
                colorRes = R.color.status_neutral;
                break;
            default:
                bgRes = R.drawable.bg_pill_error;
                colorRes = R.color.status_error;
                break;
        }
        badge.setBackground(ContextCompat.getDrawable(this, bgRes));
        badge.setTextColor(ContextCompat.getColor(this, colorRes));
        openBtn.setVisibility(st.installedPackage != null ? View.VISIBLE : View.GONE);
    }

    private void showTutorialDialog() {
        View dView = LayoutInflater.from(this).inflate(R.layout.dialog_tutorial, null);
        AlertDialog dialog = new AlertDialog.Builder(this).setView(dView).create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        }
        Button btnOk = dView.findViewById(R.id.btn_tutorial_action);
        btnOk.setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }

    private static int parseIntSafe(String raw) {
        if (raw == null) return 0;
        String clean = raw.replaceAll("[^0-9]", "");
        if (clean.isEmpty()) return 0;
        try {
            return Integer.parseInt(clean);
        } catch (Exception e) {
            return 0;
        }
    }
}
