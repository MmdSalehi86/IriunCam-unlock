package com.iriun.webcam;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.method.LinkMovementMethod;
import android.text.style.URLSpan;
import android.util.Log;
import android.util.Size;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.OrientationEventListener;
import android.view.ScaleGestureDetector;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatSeekBar;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.preference.PreferenceManager;

import com.android.billingclient.api.AcknowledgePurchaseParams;
import com.android.billingclient.api.BillingClient;
import com.android.billingclient.api.BillingClientStateListener;
import com.android.billingclient.api.BillingFlowParams;
import com.android.billingclient.api.BillingResult;
import com.android.billingclient.api.PendingPurchasesParams;
import com.android.billingclient.api.ProductDetails;
import com.android.billingclient.api.Purchase;
import com.android.billingclient.api.PurchasesUpdatedListener;
import com.android.billingclient.api.QueryProductDetailsParams;
import com.android.billingclient.api.QueryPurchasesParams;
import com.google.android.gms.ads.AdRequest;
import com.google.android.gms.ads.AdSize;
import com.google.android.gms.ads.AdView;
import com.google.android.gms.ads.LoadAdError;
import com.google.android.gms.ads.MobileAds;
import com.google.android.gms.ads.rewarded.RewardedAd;
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback;
import com.google.android.ump.ConsentInformation;
import com.google.android.ump.ConsentRequestParameters;
import com.google.android.ump.UserMessagingPlatform;
import com.google.firebase.analytics.FirebaseAnalytics;
import com.jacksoftw.webcam.R;

import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainActivity extends AppCompatActivity implements View.OnClickListener, PurchasesUpdatedListener {

    private static final String TAG = "MainActivity";
    private static final int REQUEST_PERMISSIONS = 1001;
    private static final String PRO_PRODUCT_ID = "webcam.pro";
    private static final String BANNER_AD_UNIT_ID = "ca-app-pub-3564747665147940/6856286066";
    private static final String REWARDED_AD_UNIT_ID = "ca-app-pub-3564747665147940/4624704319";

    public static final String APP_VERSION = "2.9.7";
    public static boolean isProVersion = false;
    public static boolean isTrialVersion = false;

    static {
        System.loadLibrary("native-lib");
    }

    // Native JNI bindings to libnative-lib.so
    private native void nativeCreate();
    private native void nativeDestroy();

    // JNI callback
    public void a(int code, int value) {
        Log.d(TAG, "Native callback a(" + code + ", " + value + ")");
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean adsInitialized = new AtomicBoolean(false);

    private LocalService localService;
    private boolean serviceBound;
    private SharedPreferences sharedPreferences;
    private FirebaseAnalytics firebaseAnalytics;
    private ConnectivityManager connectivityManager;
    private SensorManager sensorManager;
    private OrientationEventListener orientationListener;

    // Billing & Ads
    private BillingClient billingClient;
    private ProductDetails proProductDetails;
    private ConsentInformation consentInformation;
    private AdView adView;
    private RewardedAd rewardedAd;

    // Views
    private AutoFitTextureView textureView;
    private ImageView noCameraView;
    private ImageView cameraIdView;
    private GridLayout hGrid;
    private GridLayout vGrid;
    private View levelerView;
    private ImageView focusImage;
    private ImageView focusLockImage;
    private ImageView focusUnlockImage;

    private LinearLayout videoLayout;
    private ImageButton proButton;
    private ImageButton settingsButton;
    private ImageButton newVersionButton;
    private ImageButton cameraButton;
    private ImageButton micButton;
    private ImageButton flipButton;
    private ImageButton torchButton;
    private ImageButton isoButton;
    private ImageButton exposureTimeButton;
    private ImageButton exposureBiasButton;
    private ImageButton wbButton;
    private ImageButton focusButton;

    private LinearLayout isoLayout;
    private ImageButton autoIsoButton;
    private TextView isoMinText;
    private TextView isoText;
    private TextView isoMaxText;
    private AppCompatSeekBar isoSlider;

    private LinearLayout exposureTimeLayout;
    private ImageButton autoExposureTimeButton;
    private TextView exposureTimeText;
    private AppCompatSeekBar exposureTimeSlider;

    private LinearLayout exposureBiasLayout;
    private TextView exposureBiasText;
    private AppCompatSeekBar exposureBiasSlider;

    private LinearLayout wbLayout;
    private ImageButton autoWbButton;
    private TextView wbText;
    private AppCompatSeekBar wbSlider;

    private LinearLayout focusLayout;
    private ImageButton autoFocusButton;
    private AppCompatSeekBar focusSlider;

    private LinearLayout statusLayout;
    private TextView textStatusNoWiFi;
    private LinearLayout textStatusNoServer;
    private TextView textEnableUSB;
    private TextView textUSBDebugging;
    private TextView textUSBTethering;

    private LinearLayout permissionLayout;
    private TextView permissionTextExt;
    private Button permissionOk;

    private LinearLayout proLayout;
    private TextView proPriceText;
    private LinearLayout adTextLayout;
    private Button adTextButton;
    private TextView purchaseStatusText;
    private Button trialButton;
    private Button purchaseButton;
    private Button laterButton;

    private LinearLayout newVersionLayout;
    private FrameLayout bannerAdContainer;

    private boolean isDimmed;
    private final Runnable dimScreenRunnable = () -> {
        if (sharedPreferences != null && sharedPreferences.getBoolean("prefDimScreen", false)) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.screenBrightness = 0.01f;
            getWindow().setAttributes(lp);
            isDimmed = true;
        }
    };

    private final BroadcastReceiver closeReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            finish();
        }
    };

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            LocalService.LocalBinder localBinder = (LocalService.LocalBinder) binder;
            localService = localBinder.getService();
            localService.activity = MainActivity.this;
            serviceBound = true;
            if (textureView != null && textureView.isAvailable()) {
                localService.setTextureView(textureView);
            }
            updateMicButton(LocalService.micState == 2);
            setTorchButtonVisible(localService.flashAvailable);
            updateConnectionStatus();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            if (localService != null) {
                localService.activity = null;
            }
            localService = null;
            serviceBound = false;
        }
    };

    private final TextureView.SurfaceTextureListener surfaceTextureListener = new TextureView.SurfaceTextureListener() {
        @Override
        public void onSurfaceTextureAvailable(@NonNull SurfaceTexture surface, int width, int height) {
            if (localService != null) {
                localService.setTextureView(textureView);
            }
        }

        @Override
        public void onSurfaceTextureSizeChanged(@NonNull SurfaceTexture surface, int width, int height) {
        }

        @Override
        public boolean onSurfaceTextureDestroyed(@NonNull SurfaceTexture surface) {
            if (localService != null) {
                localService.setTextureView(null);
            }
            return true;
        }

        @Override
        public void onSurfaceTextureUpdated(@NonNull SurfaceTexture surface) {
        }
    };

    private final ConnectivityManager.NetworkCallback networkCallback = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onAvailable(@NonNull Network network) {
            runOnUiThread(() -> updateConnectionStatus());
        }

        @Override
        public void onLost(@NonNull Network network) {
            runOnUiThread(() -> updateConnectionStatus());
        }
    };

    private final SensorEventListener accelerometerListener = new SensorEventListener() {
        @Override
        public void onSensorChanged(SensorEvent event) {
            if (levelerView == null || levelerView.getVisibility() != View.VISIBLE) return;
            float ax = event.values[0];
            float ay = event.values[1];
            float angle = (float) Math.toDegrees(Math.atan2(ax, ay));
            levelerView.setRotation(angle);
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_main);
        nativeCreate();

        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this);
        try {
            firebaseAnalytics = FirebaseAnalytics.getInstance(this);
        } catch (Exception ignored) {
        }

        bindViews();
        setupListeners();
        setupTouchGestures();
        setupSensors();
        setupBilling();
        setupConsentAndAds();

        IntentFilter closeFilter = new IntentFilter(LocalService.ACTION_CLOSE);
        ContextCompat.registerReceiver(this, closeReceiver, closeFilter, ContextCompat.RECEIVER_NOT_EXPORTED);

        connectivityManager = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (connectivityManager != null) {
            NetworkRequest req = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                    .build();
            connectivityManager.registerNetworkCallback(req, networkCallback);
        }
    }

    private void bindViews() {
        textureView = findViewById(R.id.texture);
        noCameraView = findViewById(R.id.noCameraView);
        cameraIdView = findViewById(R.id.cameraIdView);
        hGrid = findViewById(R.id.hgrid);
        vGrid = findViewById(R.id.vgrid);
        levelerView = findViewById(R.id.leveler);
        focusImage = findViewById(R.id.focusImage);
        focusLockImage = findViewById(R.id.focusLockImage);
        focusUnlockImage = findViewById(R.id.focusUnlockImage);

        videoLayout = findViewById(R.id.videoLayout);
        proButton = findViewById(R.id.proButton);
        settingsButton = findViewById(R.id.settings);
        newVersionButton = findViewById(R.id.newVersionButton);
        cameraButton = findViewById(R.id.camera);
        micButton = findViewById(R.id.mic);
        flipButton = findViewById(R.id.flip);
        torchButton = findViewById(R.id.torch);
        isoButton = findViewById(R.id.isoButton);
        exposureTimeButton = findViewById(R.id.exposureTimeButton);
        exposureBiasButton = findViewById(R.id.exposureBiasButton);
        wbButton = findViewById(R.id.wbButton);
        focusButton = findViewById(R.id.focusButton);

        isoLayout = findViewById(R.id.isoLayout);
        autoIsoButton = findViewById(R.id.autoIsoButton);
        isoMinText = findViewById(R.id.isoMinText);
        isoText = findViewById(R.id.isoText);
        isoMaxText = findViewById(R.id.isoMaxText);
        isoSlider = findViewById(R.id.isoSlider);

        exposureTimeLayout = findViewById(R.id.exposureTimeLayout);
        autoExposureTimeButton = findViewById(R.id.autoExposureTimeButton);
        exposureTimeText = findViewById(R.id.exposureTimeText);
        exposureTimeSlider = findViewById(R.id.exposureTimeSlider);

        exposureBiasLayout = findViewById(R.id.exposureBiasLayout);
        exposureBiasText = findViewById(R.id.exposureBiasText);
        exposureBiasSlider = findViewById(R.id.exposureBiasSlider);

        wbLayout = findViewById(R.id.wbLayout);
        autoWbButton = findViewById(R.id.autoWBButton);
        wbText = findViewById(R.id.wbText);
        wbSlider = findViewById(R.id.wbSlider);

        focusLayout = findViewById(R.id.focusLayout);
        autoFocusButton = findViewById(R.id.autoFocusButton);
        focusSlider = findViewById(R.id.focusSlider);

        statusLayout = findViewById(R.id.statusLayout);
        textStatusNoWiFi = findViewById(R.id.textStatusNoWiFi);
        textStatusNoServer = findViewById(R.id.textStatusNoServer);
        textEnableUSB = findViewById(R.id.textEnableUSB);
        textUSBDebugging = findViewById(R.id.textUSBDebugging);
        textUSBTethering = findViewById(R.id.textUSBTethering);

        permissionLayout = findViewById(R.id.permissionLayout);
        permissionTextExt = findViewById(R.id.permissionTextExt);
        permissionOk = findViewById(R.id.permissionOk);

        proLayout = findViewById(R.id.proLayout);
        proPriceText = findViewById(R.id.proPrice);
        adTextLayout = findViewById(R.id.adText);
        adTextButton = findViewById(R.id.adTextButton);
        purchaseStatusText = findViewById(R.id.purchaseStatusText);
        trialButton = findViewById(R.id.trialButton);
        purchaseButton = findViewById(R.id.purchaseButton);
        laterButton = findViewById(R.id.laterButton);

        newVersionLayout = findViewById(R.id.newVersionLayout);
        bannerAdContainer = findViewById(R.id.bannerAd);
    }

    private void setupListeners() {
        textureView.setSurfaceTextureListener(surfaceTextureListener);

        View[] clickables = {
                proButton, settingsButton, newVersionButton, cameraButton, micButton,
                flipButton, torchButton, isoButton, exposureTimeButton, exposureBiasButton,
                wbButton, focusButton, autoIsoButton, autoExposureTimeButton, autoWbButton,
                autoFocusButton, permissionOk, adTextButton, trialButton, purchaseButton,
                laterButton, newVersionLayout
        };
        for (View v : clickables) {
            if (v != null) v.setOnClickListener(this);
        }

        isoSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser || localService == null) return;
                LocalService.CameraCapabilities caps = LocalService.cameraCaps;
                if (caps.isoMax > caps.isoMin) {
                    int iso = caps.isoMin + (int) (((caps.isoMax - caps.isoMin) * progress) / (float) seekBar.getMax());
                    isoText.setText(String.valueOf(iso));
                    localService.setIso(iso);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        exposureTimeSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser || localService == null) return;
                LocalService.CameraCapabilities caps = LocalService.cameraCaps;
                if (caps.expTimeMax > caps.expTimeMin) {
                    float sec = caps.expTimeMin + (((caps.expTimeMax - caps.expTimeMin) * progress) / (float) seekBar.getMax());
                    exposureTimeText.setText(String.format(Locale.US, "1/%ds", Math.max(1, Math.round(1.0f / sec))));
                    localService.setExposureTime((int) (sec * 1.0E9f));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        exposureBiasSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser || localService == null) return;
                LocalService.CameraCapabilities caps = LocalService.cameraCaps;
                int step = caps.expBiasMin + progress;
                exposureBiasText.setText(String.format(Locale.US, "%+.1f EV", step * caps.expBiasStep));
                localService.setExposureBiasSteps(step);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        wbSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser || localService == null) return;
                int kelvin = LocalService.cameraCaps.wbMin + progress;
                wbText.setText(kelvin + "K");
                localService.setWhiteBalance(kelvin);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        focusSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser || localService == null) return;
                localService.setManualFocusNormalized(progress / (float) seekBar.getMax());
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
    }

    private void setupTouchGestures() {
        ScaleGestureDetector scaleDetector = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(@NonNull ScaleGestureDetector detector) {
                if (localService != null && isProVersion) {
                    int delta = Math.round((detector.getScaleFactor() - 1.0f) * 100.0f);
                    int nextZoom = Math.max(0, Math.min(100, localService.zoomLevel + delta));
                    localService.setZoom(nextZoom);
                }
                return true;
            }
        });

        GestureDetector tapDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onSingleTapUp(@NonNull MotionEvent e) {
                if (localService != null && textureView.getWidth() > 0 && textureView.getHeight() > 0) {
                    float nx = e.getX() / textureView.getWidth();
                    float ny = e.getY() / textureView.getHeight();
                    localService.e(nx, ny, false);
                }
                return true;
            }

            @Override
            public void onLongPress(@NonNull MotionEvent e) {
                if (localService != null && textureView.getWidth() > 0 && textureView.getHeight() > 0) {
                    float nx = e.getX() / textureView.getWidth();
                    float ny = e.getY() / textureView.getHeight();
                    localService.e(nx, ny, true);
                }
            }
        });

        textureView.setOnTouchListener((v, event) -> {
            resetScreenDimTimer();
            scaleDetector.onTouchEvent(event);
            tapDetector.onTouchEvent(event);
            if (event.getAction() == MotionEvent.ACTION_UP) {
                v.performClick();
            }
            return true;
        });
    }

    private void setupSensors() {
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        orientationListener = new OrientationEventListener(this) {
            @Override
            public void onOrientationChanged(int orientation) {
                if (orientation == ORIENTATION_UNKNOWN) return;
                int rot = getWindowManager().getDefaultDisplay().getRotation();
                if (rot != LocalService.displayRotation) {
                    LocalService.displayRotation = rot;
                    if (localService != null) {
                        localService.updateSensorRotation();
                    }
                }
            }
        };
    }

    // --- Billing ---

    private void setupBilling() {
        billingClient = BillingClient.newBuilder(this)
                .setListener(this)
                .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
                .build();
        billingClient.startConnection(new BillingClientStateListener() {
            @Override
            public void onBillingSetupFinished(@NonNull BillingResult billingResult) {
                if (billingResult.getResponseCode() == BillingClient.BillingResponseCode.OK) {
                    queryProProduct();
                    queryExistingPurchases();
                }
            }

            @Override
            public void onBillingServiceDisconnected() {
            }
        });
    }

    private void queryProProduct() {
        QueryProductDetailsParams.Product product = QueryProductDetailsParams.Product.newBuilder()
                .setProductId(PRO_PRODUCT_ID)
                .setProductType(BillingClient.ProductType.INAPP)
                .build();
        QueryProductDetailsParams params = QueryProductDetailsParams.newBuilder()
                .setProductList(Collections.singletonList(product))
                .build();
        billingClient.queryProductDetailsAsync(params, (result, productDetailsList) -> {
            if (result.getResponseCode() == BillingClient.BillingResponseCode.OK
                    && productDetailsList != null && !productDetailsList.isEmpty()) {
                proProductDetails = productDetailsList.get(0);
                ProductDetails.OneTimePurchaseOfferDetails offer = proProductDetails.getOneTimePurchaseOfferDetails();
                if (offer != null) {
                    String price = offer.getFormattedPrice();
                    runOnUiThread(() -> {
                        proPriceText.setText(getString(R.string.pro_price, price));
                        proPriceText.setVisibility(View.VISIBLE);
                    });
                }
            }
        });
    }

    private void queryExistingPurchases() {
        QueryPurchasesParams params = QueryPurchasesParams.newBuilder()
                .setProductType(BillingClient.ProductType.INAPP)
                .build();
        billingClient.queryPurchasesAsync(params, (result, purchases) -> {
            if (result.getResponseCode() == BillingClient.BillingResponseCode.OK && purchases != null) {
                handlePurchases(purchases);
            }
        });
    }

    @Override
    public void onPurchasesUpdated(@NonNull BillingResult billingResult, @Nullable List<Purchase> purchases) {
        if (billingResult.getResponseCode() == BillingClient.BillingResponseCode.OK && purchases != null) {
            handlePurchases(purchases);
        } else if (billingResult.getResponseCode() != BillingClient.BillingResponseCode.USER_CANCELED) {
            runOnUiThread(() -> {
                purchaseStatusText.setText(getString(R.string.pro_purchase_failed, billingResult.getResponseCode()));
                purchaseStatusText.setVisibility(View.VISIBLE);
            });
        }
    }

    private void handlePurchases(List<Purchase> purchases) {
        for (Purchase purchase : purchases) {
            if (purchase.getPurchaseState() == Purchase.PurchaseState.PURCHASED) {
                if (purchase.getProducts().contains(PRO_PRODUCT_ID)) {
                    isProVersion = true;
                    isTrialVersion = false;
                    if (!purchase.isAcknowledged()) {
                        AcknowledgePurchaseParams ackParams = AcknowledgePurchaseParams.newBuilder()
                                .setPurchaseToken(purchase.getPurchaseToken())
                                .build();
                        billingClient.acknowledgePurchase(ackParams, result -> {});
                    }
                    runOnUiThread(this::updateProUiState);
                }
            } else if (purchase.getPurchaseState() == Purchase.PurchaseState.PENDING) {
                runOnUiThread(() -> {
                    purchaseStatusText.setText(R.string.pro_purchase_pending);
                    purchaseStatusText.setVisibility(View.VISIBLE);
                });
            }
        }
    }

    private void launchProPurchase() {
        if (billingClient == null || !billingClient.isReady() || proProductDetails == null) {
            showToast(Toast.LENGTH_SHORT, "Billing service not ready");
            return;
        }
        BillingFlowParams.ProductDetailsParams productParams =
                BillingFlowParams.ProductDetailsParams.newBuilder()
                        .setProductDetails(proProductDetails)
                        .build();
        BillingFlowParams flowParams = BillingFlowParams.newBuilder()
                .setProductDetailsParamsList(Collections.singletonList(productParams))
                .build();
        billingClient.launchBillingFlow(this, flowParams);
    }

    // --- Consent & Ads ---

    private void setupConsentAndAds() {
        ConsentRequestParameters params = new ConsentRequestParameters.Builder().build();
        consentInformation = UserMessagingPlatform.getConsentInformation(this);
        consentInformation.requestConsentInfoUpdate(
                this,
                params,
                () -> UserMessagingPlatform.loadAndShowConsentFormIfRequired(this, formError -> {
                    if (consentInformation.canRequestAds()) {
                        initializeMobileAds();
                    }
                }),
                requestError -> {
                    if (consentInformation.canRequestAds()) {
                        initializeMobileAds();
                    }
                });
        if (consentInformation.canRequestAds()) {
            initializeMobileAds();
        }
    }

    private void initializeMobileAds() {
        if (isProVersion || adsInitialized.getAndSet(true)) return;
        MobileAds.initialize(this, status -> runOnUiThread(() -> {
            loadBannerAd();
            loadRewardedAd();
        }));
    }

    private void loadBannerAd() {
        if (isProVersion || bannerAdContainer == null) return;
        adView = new AdView(this);
        adView.setAdUnitId(BANNER_AD_UNIT_ID);
        adView.setAdSize(AdSize.BANNER);
        bannerAdContainer.removeAllViews();
        bannerAdContainer.addView(adView);
        adView.loadAd(new AdRequest.Builder().build());
    }

    private void loadRewardedAd() {
        if (isProVersion) return;
        RewardedAd.load(this, REWARDED_AD_UNIT_ID, new AdRequest.Builder().build(), new RewardedAdLoadCallback() {
            @Override
            public void onAdLoaded(@NonNull RewardedAd ad) {
                rewardedAd = ad;
                runOnUiThread(() -> {
                    if (adTextLayout != null) adTextLayout.setVisibility(View.VISIBLE);
                });
            }

            @Override
            public void onAdFailedToLoad(@NonNull LoadAdError loadAdError) {
                rewardedAd = null;
            }
        });
    }

    // --- Permissions & Service Startup ---

    private boolean hasRequiredPermissions() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestRequiredPermissions() {
        List<String> perms = new ArrayList<>();
        perms.add(Manifest.permission.CAMERA);
        perms.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        ActivityCompat.requestPermissions(this, perms.toArray(new String[0]), REQUEST_PERMISSIONS);
    }

    private void startAndBindService() {
        Intent serviceIntent = new Intent(this, LocalService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent);
        } else {
            startService(serviceIntent);
        }
        bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_PERMISSIONS) {
            if (hasRequiredPermissions()) {
                permissionLayout.setVisibility(View.GONE);
                startAndBindService();
            } else {
                permissionLayout.setVisibility(View.VISIBLE);
                permissionTextExt.setVisibility(View.VISIBLE);
            }
        }
    }

    // --- Activity Lifecycle ---

    @Override
    protected void onResume() {
        super.onResume();
        applyOrientationPreference();
        updateProUiState();
        updateGridAndLeveler();
        resetScreenDimTimer();

        if (orientationListener != null && orientationListener.canDetectOrientation()) {
            orientationListener.enable();
        }
        if (sensorManager != null && sharedPreferences.getBoolean("prefGrid", false) && isProVersion) {
            Sensor accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if (accel != null) {
                sensorManager.registerListener(accelerometerListener, accel, SensorManager.SENSOR_DELAY_UI);
            }
        }

        if (hasRequiredPermissions()) {
            permissionLayout.setVisibility(View.GONE);
            startAndBindService();
        } else {
            permissionLayout.setVisibility(View.VISIBLE);
        }
        updateConnectionStatus();
    }

    @Override
    protected void onPause() {
        mainHandler.removeCallbacks(dimScreenRunnable);
        if (orientationListener != null) {
            orientationListener.disable();
        }
        if (sensorManager != null) {
            sensorManager.unregisterListener(accelerometerListener);
        }
        if (serviceBound) {
            if (localService != null) {
                localService.activity = null;
            }
            unbindService(serviceConnection);
            serviceBound = false;
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        try {
            unregisterReceiver(closeReceiver);
        } catch (Exception ignored) {
        }
        if (connectivityManager != null) {
            try {
                connectivityManager.unregisterNetworkCallback(networkCallback);
            } catch (Exception ignored) {
            }
        }
        if (adView != null) {
            adView.destroy();
        }
        if (billingClient != null) {
            billingClient.endConnection();
        }
        nativeDestroy();
        super.onDestroy();
    }

    // --- UI Helpers called by LocalService ---

    public void showToast(int duration, String message) {
        runOnUiThread(() -> Toast.makeText(MainActivity.this, message, duration).show());
    }

    public void showCameraPreview(boolean show) {
        if (textureView != null) textureView.setVisibility(show ? View.VISIBLE : View.INVISIBLE);
        if (noCameraView != null) noCameraView.setVisibility(show ? View.GONE : View.VISIBLE);
    }

    public void setTorchButtonVisible(boolean visible) {
        if (torchButton != null) {
            torchButton.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    public void setCameraSwitchEnabled(boolean enabled) {
        if (cameraButton != null) {
            cameraButton.setEnabled(enabled);
        }
    }

    public void updateMicButton(boolean micOn) {
        if (micButton == null) return;
        if (LocalService.micState == 1) {
            micButton.setImageResource(R.drawable.ic_mic_blocked);
        } else {
            micButton.setImageResource(micOn ? R.drawable.ic_mic_on : R.drawable.ic_mic_off);
        }
    }

    public void updatePreviewLayout(Size encodeSize, boolean flipped) {
        if (textureView == null || encodeSize == null) return;
        textureView.flipped = flipped;
        textureView.rotation = LocalService.displayRotation;
        textureView.setAspectRatio(encodeSize.getWidth(), encodeSize.getHeight());
    }

    public void onClientConnected(int connType, int clientVersion) {
        if (statusLayout != null) statusLayout.setVisibility(View.GONE);
        if (cameraIdView != null) {
            cameraIdView.setVisibility(View.VISIBLE);
            cameraIdView.setImageResource(R.drawable.status_1);
        }
    }

    public void onClientDisconnected() {
        if (statusLayout != null) statusLayout.setVisibility(View.VISIBLE);
        if (cameraIdView != null) cameraIdView.setVisibility(View.GONE);
        updateConnectionStatus();
    }

    public void showFocusIndicator(boolean unlocked, float nx, float ny) {
        if (textureView == null) return;
        if (unlocked) {
            focusUnlockImage.setX((nx * textureView.getWidth()) + textureView.getX() - (focusUnlockImage.getWidth() / 2.0f));
            focusUnlockImage.setY((ny * textureView.getHeight()) + textureView.getY() - (focusUnlockImage.getHeight() / 2.0f));
            focusUnlockImage.setAlpha(1.0f);
            Toast.makeText(this, "AE/AF unlocked", Toast.LENGTH_SHORT).show();
            mainHandler.postDelayed(() -> focusUnlockImage.setAlpha(0.0f), 2000L);
        } else if (isProVersion) {
            float x = (nx * textureView.getWidth()) + textureView.getX() - (focusImage.getWidth() / 2.0f);
            float y = (ny * textureView.getHeight()) + textureView.getY() - (focusImage.getHeight() / 2.0f);
            focusImage.setX(x);
            focusImage.setY(y);
            focusLockImage.setX(x);
            focusLockImage.setY(y);
            focusImage.setAlpha(1.0f);
            focusLockImage.setAlpha(0.0f);
            mainHandler.postDelayed(() -> {
                focusImage.setAlpha(0.0f);
                focusLockImage.setAlpha(0.0f);
            }, 1000L);
        }
    }

    public void updateConnectionStatus() {
        if (statusLayout == null) return;
        if (LocalService.isConnected) {
            statusLayout.setVisibility(View.GONE);
            return;
        }
        statusLayout.setVisibility(View.VISIBLE);

        boolean wifiConnected = false;
        if (connectivityManager != null) {
            Network active = connectivityManager.getActiveNetwork();
            if (active != null) {
                NetworkCapabilities caps = connectivityManager.getNetworkCapabilities(active);
                wifiConnected = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
            }
        }
        textStatusNoWiFi.setVisibility(wifiConnected ? View.GONE : View.VISIBLE);
        textStatusNoServer.setVisibility(wifiConnected ? View.VISIBLE : View.GONE);

        boolean usbActive = false;
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                String name = ifaces.nextElement().getName();
                if (name.contains("usb") || name.contains("rndis")) {
                    usbActive = true;
                    break;
                }
            }
        } catch (Exception ignored) {
        }

        boolean adbEnabled = Settings.Global.getInt(getContentResolver(), Settings.Global.ADB_ENABLED, 0) == 1;
        if (usbActive || adbEnabled) {
            textEnableUSB.setText(R.string.status_connect_usb);
        } else {
            textEnableUSB.setText(R.string.status_enable_usb);
            SpannableString dbgSpan = new SpannableString(getString(R.string.status_usb_debugging));
            dbgSpan.setSpan(new URLSpan("https://iriun.com/usb-debugging"), 0, dbgSpan.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            textUSBDebugging.setText(dbgSpan);
            textUSBDebugging.setMovementMethod(LinkMovementMethod.getInstance());

            SpannableString tetherSpan = new SpannableString(getString(R.string.status_usb_tethering));
            tetherSpan.setSpan(new URLSpan("https://iriun.com/usb-tethering"), 0, tetherSpan.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            textUSBTethering.setText(tetherSpan);
            textUSBTethering.setMovementMethod(LinkMovementMethod.getInstance());
        }
    }

    private void updateProUiState() {
        if (proButton != null) {
            proButton.setVisibility(isProVersion ? View.GONE : View.VISIBLE);
        }
        if (bannerAdContainer != null) {
            bannerAdContainer.setVisibility(isProVersion ? View.GONE : View.VISIBLE);
        }
    }

    private void updateGridAndLeveler() {
        boolean show = isProVersion && sharedPreferences != null && sharedPreferences.getBoolean("prefGrid", false);
        int vis = show ? View.VISIBLE : View.GONE;
        if (hGrid != null) hGrid.setVisibility(vis);
        if (vGrid != null) vGrid.setVisibility(vis);
        if (levelerView != null) levelerView.setVisibility(vis);
    }

    private void applyOrientationPreference() {
        if (sharedPreferences == null) return;
        String orient = sharedPreferences.getString("prefOrientation", "0");
        switch (orient) {
            case "1":
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
                break;
            case "2":
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT);
                break;
            case "3":
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE);
                break;
            case "4":
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
                break;
            default:
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
                break;
        }
    }

    private void resetScreenDimTimer() {
        mainHandler.removeCallbacks(dimScreenRunnable);
        if (isDimmed) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
            getWindow().setAttributes(lp);
            isDimmed = false;
        }
        if (sharedPreferences != null && sharedPreferences.getBoolean("prefDimScreen", false)) {
            mainHandler.postDelayed(dimScreenRunnable, 30000L);
        }
    }

    private void hideAllControlOverlays() {
        isoLayout.setVisibility(View.GONE);
        exposureTimeLayout.setVisibility(View.GONE);
        exposureBiasLayout.setVisibility(View.GONE);
        wbLayout.setVisibility(View.GONE);
        focusLayout.setVisibility(View.GONE);
    }

    private void toggleOverlay(LinearLayout target) {
        boolean wasVisible = target.getVisibility() == View.VISIBLE;
        hideAllControlOverlays();
        if (!wasVisible) {
            target.setVisibility(View.VISIBLE);
        }
    }

    // --- Click Handling ---

    @Override
    public void onClick(View v) {
        resetScreenDimTimer();
        int id = v.getId();

        if (id == R.id.permissionOk) {
            requestRequiredPermissions();
        } else if (id == R.id.settings) {
            startActivity(new Intent(this, SettingsActivity.class));
        } else if (id == R.id.proButton) {
            proLayout.setVisibility(View.VISIBLE);
        } else if (id == R.id.laterButton) {
            proLayout.setVisibility(View.GONE);
        } else if (id == R.id.purchaseButton) {
            launchProPurchase();
        } else if (id == R.id.adTextButton) {
            if (rewardedAd != null) {
                rewardedAd.show(this, rewardItem -> {
                    isProVersion = true;
                    isTrialVersion = true;
                    proLayout.setVisibility(View.GONE);
                    updateProUiState();
                });
            }
        } else if (id == R.id.camera) {
            if (localService != null) localService.switchToNextCamera();
        } else if (id == R.id.mic) {
            if (localService != null && LocalService.micState != 1) {
                boolean enable = LocalService.micState != 2;
                localService.setMicEnabled(enable);
                updateMicButton(enable);
            }
        } else if (id == R.id.flip) {
            if (localService != null) localService.toggleFlip();
        } else if (id == R.id.torch) {
            if (localService != null) localService.toggleTorch();
        } else if (id == R.id.isoButton) {
            if (!isProVersion) { proLayout.setVisibility(View.VISIBLE); return; }
            isoMinText.setText(String.valueOf(LocalService.cameraCaps.isoMin));
            isoMaxText.setText(String.valueOf(LocalService.cameraCaps.isoMax));
            toggleOverlay(isoLayout);
        } else if (id == R.id.exposureTimeButton) {
            if (!isProVersion) { proLayout.setVisibility(View.VISIBLE); return; }
            toggleOverlay(exposureTimeLayout);
        } else if (id == R.id.exposureBiasButton) {
            if (!isProVersion) { proLayout.setVisibility(View.VISIBLE); return; }
            int range = Math.max(1, LocalService.cameraCaps.expBiasMax - LocalService.cameraCaps.expBiasMin);
            exposureBiasSlider.setMax(range);
            if (localService != null) {
                exposureBiasSlider.setProgress(localService.exposureBias - LocalService.cameraCaps.expBiasMin);
            }
            toggleOverlay(exposureBiasLayout);
        } else if (id == R.id.wbButton) {
            if (!isProVersion) { proLayout.setVisibility(View.VISIBLE); return; }
            wbSlider.setMax(Math.max(1, LocalService.cameraCaps.wbMax - LocalService.cameraCaps.wbMin));
            toggleOverlay(wbLayout);
        } else if (id == R.id.focusButton) {
            if (!isProVersion) { proLayout.setVisibility(View.VISIBLE); return; }
            toggleOverlay(focusLayout);
        } else if (id == R.id.autoIsoButton) {
            if (localService != null) localService.setIso(-1);
            autoIsoButton.setImageResource(R.drawable.unlock);
        } else if (id == R.id.autoExposureTimeButton) {
            if (localService != null) localService.setExposureTime(-1);
            autoExposureTimeButton.setImageResource(R.drawable.unlock);
        } else if (id == R.id.autoWBButton) {
            if (localService != null) localService.setWhiteBalance(-1);
            autoWbButton.setImageResource(R.drawable.unlock);
        } else if (id == R.id.autoFocusButton) {
            if (localService != null) localService.setManualFocusNormalized(-1.0f);
            autoFocusButton.setImageResource(R.drawable.unlock);
        } else if (id == R.id.newVersionButton) {
            newVersionLayout.setVisibility(
                    newVersionLayout.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
        } else if (id == R.id.newVersionLayout) {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://iriun.com")));
        }
    }
}
