package id.replyforge.agent;

import android.Manifest;
import android.content.Intent;

import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import org.json.JSONObject;

/**
 * 3-Step Guided Onboarding Wizard:
 * Step 1: Mandatory First-Run Tutorial (WA Business Auto-Detect + Shopee Login Prerequisite + Privacy Shield)
 * Step 2: Store Profile & Mandatory Store City (100% dynamic)
 * Step 3: Live OS Permission & Real Channel Detector
 */
public class OnboardingActivity extends AppCompatActivity {

    private static final int REQ_POST_NOTIF = 1001;

    private static final String[] CATEGORIES = {
            "Fashion & Pakaian",
            "Makanan & Minuman / Kuliner",
            "Aksesoris, Kerajinan & Merchandise",
            "Kecantikan & Perawatan",
            "Elektronik & Gadget",
            "Kebutuhan Rumah Tangga",
            "Lainnya"
    };

    private ReplyForgeDb db;
    private int currentStep = 1;

    private ScrollView svOnboarding;
    private TextView tvStepCounter;
    private View stepBar1, stepBar2, stepBar3;
    private View layoutStep1, layoutStep2, layoutStep3;
    private Button btnStepBack, btnStepNext;

    private EditText etStoreName, etStoreCity, etCutoff, etShopeeHandle, etBankAccount;
    private Spinner spinnerCategory;

    private TextView tvPermStatus;
    private Button btnGrantPerm, btnGrantPostNotif;
    private TextView tvWaBadge, tvWaDesc, tvShopeeBadge, tvShopeeDesc;
    private Button btnOpenWa, btnOpenShopee;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        db = ReplyForgeDb.getInstance(this);

        boolean forceRerun = getIntent().getBooleanExtra("force_rerun", false);
        if (!forceRerun && db.isOnboardingCompleted()) {
            startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }

        setContentView(R.layout.activity_onboarding);
        bindViews();
        populateExistingStoreProfile();
        setupListeners();
        renderStep(1, true, false);
    }

    private void bindViews() {
        svOnboarding = findViewById(R.id.sv_onboarding);
        tvStepCounter = findViewById(R.id.tv_step_counter);
        stepBar1 = findViewById(R.id.step_bar_1);
        stepBar2 = findViewById(R.id.step_bar_2);
        stepBar3 = findViewById(R.id.step_bar_3);

        layoutStep1 = findViewById(R.id.layout_step_1);
        layoutStep2 = findViewById(R.id.layout_step_2);
        layoutStep3 = findViewById(R.id.layout_step_3);

        btnStepBack = findViewById(R.id.btn_step_back);
        btnStepNext = findViewById(R.id.btn_step_next);

        etStoreName = findViewById(R.id.et_store_name);
        spinnerCategory = findViewById(R.id.spinner_category);
        etStoreCity = findViewById(R.id.et_store_city);
        etCutoff = findViewById(R.id.et_cutoff);
        etShopeeHandle = findViewById(R.id.et_shopee_handle);
        etBankAccount = findViewById(R.id.et_bank_account);

        tvPermStatus = findViewById(R.id.tv_perm_status);
        btnGrantPerm = findViewById(R.id.btn_grant_perm);
        btnGrantPostNotif = findViewById(R.id.btn_grant_post_notif);

        tvWaBadge = findViewById(R.id.tv_onb_wa_badge);
        tvWaDesc = findViewById(R.id.tv_onb_wa_desc);
        btnOpenWa = findViewById(R.id.btn_onb_open_wa);

        tvShopeeBadge = findViewById(R.id.tv_onb_shopee_badge);
        tvShopeeDesc = findViewById(R.id.tv_onb_shopee_desc);
        btnOpenShopee = findViewById(R.id.btn_onb_open_shopee);

        ArrayAdapter<String> catAdapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_dropdown_item, CATEGORIES);
        spinnerCategory.setAdapter(catAdapter);

        UiMotion.attachPressScale(btnStepBack);
        UiMotion.attachPressScale(btnStepNext);
        UiMotion.attachPressScale(btnGrantPerm);
        UiMotion.attachPressScale(btnGrantPostNotif);
    }

    private void populateExistingStoreProfile() {
        JSONObject settings = db.getSettings();
        String savedName = settings.optString("storeName", "");
        String savedCity = settings.optString("storeCity", "");
        String savedCutoff = settings.optString("cutoff", "16.00");
        String savedHandle = settings.optString("shopeeHandle", "");
        String savedBank = settings.optString("bankAccount", "");
        String savedCat = settings.optString("category", "");

        if (!savedName.isEmpty()) etStoreName.setText(savedName);
        if (!savedCity.isEmpty()) etStoreCity.setText(savedCity);
        etCutoff.setText(savedCutoff.isEmpty() ? "16.00" : savedCutoff);
        if (!savedHandle.isEmpty()) etShopeeHandle.setText(savedHandle);
        if (!savedBank.isEmpty()) etBankAccount.setText(savedBank);

        for (int i = 0; i < CATEGORIES.length; i++) {
            if (CATEGORIES[i].equalsIgnoreCase(savedCat)) {
                spinnerCategory.setSelection(i);
                break;
            }
        }
    }

    private void setupListeners() {
        btnStepBack.setOnClickListener(v -> {
            if (currentStep > 1) {
                renderStep(currentStep - 1, false, true);
            }
        });

        btnStepNext.setOnClickListener(v -> {
            if (currentStep == 1) {
                renderStep(2, true, true);
            } else if (currentStep == 2) {
                if (validateAndSaveStoreProfile()) {
                    renderStep(3, true, true);
                }
            } else {
                finishOnboarding();
            }
        });

        btnGrantPerm.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            } catch (Exception e) {
                Toast.makeText(this, "Buka Pengaturan HP > Akses Notifikasi lalu aktifkan ReplyForge.", Toast.LENGTH_LONG).show();
            }
        });

        btnGrantPostNotif.setOnClickListener(v -> {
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
            String shopeePkg = ChannelConnectionDetector.findInstalledShopeePackage(this);
            if (shopeePkg == null || !ChannelConnectionDetector.launchPackage(this, shopeePkg)) {
                Toast.makeText(this, "Aplikasi Shopee / Shopee Seller belum terpasang di HP ini.", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private boolean validateAndSaveStoreProfile() {
        String name = etStoreName.getText().toString().trim();
        String city = etStoreCity.getText().toString().trim();
        String cutoff = etCutoff.getText().toString().trim();
        String shopeeHandle = etShopeeHandle.getText().toString().trim();
        String bank = etBankAccount.getText().toString().trim();
        String category = spinnerCategory.getSelectedItem() != null
                ? spinnerCategory.getSelectedItem().toString()
                : CATEGORIES[0];

        if (name.isEmpty()) {
            etStoreName.setError("Nama toko wajib diisi");
            etStoreName.requestFocus();
            return false;
        }
        if (city.isEmpty()) {
            etStoreCity.setError("Kota asal pengiriman wajib diisi");
            etStoreCity.requestFocus();
            return false;
        }
        if (cutoff.isEmpty()) {
            cutoff = "16.00";
        }

        db.setSetting("storeName", name);
        db.setSetting("category", category);
        db.setSetting("storeCity", city);
        db.setSetting("cutoff", cutoff);
        db.setSetting("shopeeHandle", shopeeHandle);
        db.setSetting("bankAccount", bank);
        db.setSetting("mode", "autopilot");
        db.setSetting("tone", "santai");
        return true;
    }

    private void renderStep(int step, boolean forward, boolean animate) {
        currentStep = step;
        tvStepCounter.setText("Langkah " + step + " dari 3");

        stepBar1.setBackground(ContextCompat.getDrawable(this, R.drawable.bg_pill_tangerine));
        stepBar2.setBackground(ContextCompat.getDrawable(this,
                step >= 2 ? R.drawable.bg_pill_tangerine : R.drawable.bg_pill_neutral));
        stepBar3.setBackground(ContextCompat.getDrawable(this,
                step >= 3 ? R.drawable.bg_pill_tangerine : R.drawable.bg_pill_neutral));

        layoutStep1.setVisibility(step == 1 ? View.VISIBLE : View.GONE);
        layoutStep2.setVisibility(step == 2 ? View.VISIBLE : View.GONE);
        layoutStep3.setVisibility(step == 3 ? View.VISIBLE : View.GONE);

        if (animate) {
            View target = step == 1 ? layoutStep1 : (step == 2 ? layoutStep2 : layoutStep3);
            UiMotion.animateStepReveal(target, forward);
        }

        btnStepBack.setVisibility(step > 1 ? View.VISIBLE : View.GONE);
        if (step == 1) {
            btnStepNext.setText("Lanjut Isi Profil Toko");
        } else if (step == 2) {
            btnStepNext.setText("Lanjut Cek Koneksi Kanal");
        } else {
            btnStepNext.setText("Masuk ke Beranda");
            refreshLiveConnectionStatus();
        }

        if (svOnboarding != null) {
            svOnboarding.post(() -> svOnboarding.scrollTo(0, 0));
        }
    }

    private void finishOnboarding() {
        db.setOnboardingCompleted(true);
        db.setSetting("tutorial_shown", "1");

        if (ChannelConnectionDetector.isPostNotificationsGranted(this)) {
            ReplyForgeForegroundService.start(this);
        }

        String storeName = db.getSettings().optString("storeName", "Toko Anda");
        Toast.makeText(this, "Profil " + storeName + " siap digunakan.", Toast.LENGTH_SHORT).show();
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
        overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left);
        finish();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (currentStep == 3) {
            refreshLiveConnectionStatus();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_POST_NOTIF) {
            refreshLiveConnectionStatus();
        }
    }

    private void refreshLiveConnectionStatus() {
        boolean listenerOn = ChannelConnectionDetector.isNotificationListenerEnabled(this);
        boolean postNotifOn = ChannelConnectionDetector.isPostNotificationsGranted(this);

        if (listenerOn) {
            tvPermStatus.setText("Aktif");
            tvPermStatus.setBackground(ContextCompat.getDrawable(this, R.drawable.bg_pill_connected));
            tvPermStatus.setTextColor(ContextCompat.getColor(this, R.color.status_connected));
            btnGrantPerm.setEnabled(false);
            btnGrantPerm.setText("Akses Notifikasi Sudah Aktif");
        } else {
            tvPermStatus.setText("Belum Aktif");
            tvPermStatus.setBackground(ContextCompat.getDrawable(this, R.drawable.bg_pill_error));
            tvPermStatus.setTextColor(ContextCompat.getColor(this, R.color.status_error));
            btnGrantPerm.setEnabled(true);
            btnGrantPerm.setText("Buka Pengaturan Akses Notifikasi");
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !postNotifOn) {
            btnGrantPostNotif.setVisibility(View.VISIBLE);
        } else {
            btnGrantPostNotif.setVisibility(View.GONE);
        }



        if (listenerOn && postNotifOn) {
            ReplyForgeForegroundService.start(this);
        }

        ChannelConnectionDetector.ChannelStatus wa = ChannelConnectionDetector.getWhatsAppStatus(this, db);
        applyChannelRowUi(wa, tvWaBadge, tvWaDesc, btnOpenWa, "Buka WhatsApp Business >");

        ChannelConnectionDetector.ChannelStatus shopee = ChannelConnectionDetector.getShopeeStatus(this, db);
        applyChannelRowUi(shopee, tvShopeeBadge, tvShopeeDesc, btnOpenShopee, "Buka Shopee untuk Cek Login >");
    }

    private void applyChannelRowUi(ChannelConnectionDetector.ChannelStatus status,
                                   TextView badge, TextView desc, Button actionBtn, String actionText) {
        badge.setText(status.shortLabel);
        desc.setText(status.detail);

        int pillBg;
        int textColor;
        switch (status.state) {
            case CONNECTED_ACTIVE:
                pillBg = R.drawable.bg_pill_connected;
                textColor = R.color.status_connected;
                break;
            case WAITING_SIGNAL:
                pillBg = R.drawable.bg_pill_waiting;
                textColor = R.color.status_waiting;
                break;
            case DISABLED_BY_USER:
                pillBg = R.drawable.bg_pill_neutral;
                textColor = R.color.status_neutral;
                break;
            default:
                pillBg = R.drawable.bg_pill_error;
                textColor = R.color.status_error;
                break;
        }
        badge.setBackground(ContextCompat.getDrawable(this, pillBg));
        badge.setTextColor(ContextCompat.getColor(this, textColor));
        actionBtn.setText(actionText);
        actionBtn.setVisibility(status.installedPackage != null ? View.VISIBLE : View.GONE);
    }
}
