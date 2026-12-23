package com.iriun.webcam;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.Drawable;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.ColorSpaceTransform;
import android.hardware.camera2.params.MeteringRectangle;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.RggbChannelVector;
import android.hardware.camera2.params.SessionConfiguration;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.Range;
import android.util.Rational;
import android.util.Size;
import android.util.SparseIntArray;
import android.view.Surface;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.preference.PreferenceManager;

import com.google.firebase.analytics.FirebaseAnalytics;
import com.jacksoftw.webcam.R;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

public class LocalService extends Service {

    private static final String TAG = "LocalService";
    public static final String ACTION_CLOSE = "com.iriun.webcam.close";

    public static final class CameraCapabilities {
        public int isoMin;
        public int isoMax;
        public float expTimeMin;
        public float expTimeMax;
        public int expBiasMin;
        public int expBiasMax;
        public float expBiasStep;
        public short wbMin = 2000;
        public short wbMax = 2000;
        public float minFocusDistance;

        public void reset() {
            isoMin = 0;
            isoMax = 0;
            expTimeMin = 0.0f;
            expTimeMax = 0.0f;
            expBiasMin = 0;
            expBiasMax = 0;
            expBiasStep = 0.0f;
            wbMin = 2000;
            wbMax = 2000;
            minFocusDistance = 0.0f;
        }
    }

    public static final class VideoFormatSpec {
        public final int width;
        public final int height;
        public final int fps;

        public VideoFormatSpec(int width, int height, int fps) {
            this.width = width;
            this.height = height;
            this.fps = fps;
        }

        public Size toSize() {
            return new Size(width, height);
        }
    }

    public final class LocalBinder extends Binder {
        public LocalService getService() {
            return LocalService.this;
        }
    }

    public static final SparseIntArray ORIENTATIONS = new SparseIntArray();
    public static List<VideoFormatSpec> supportedFormats;
    public static int displayRotation = 1;
    public static final CameraCapabilities cameraCaps = new CameraCapabilities();
    public static boolean isConnected;
    public static int micState = 2; // 1 = blocked, 2 = on, 3 = muted

    static {
        ORIENTATIONS.append(0, 90);
        ORIENTATIONS.append(1, 0);
        ORIENTATIONS.append(2, 270);
        ORIENTATIONS.append(3, 180);
        System.loadLibrary("native-lib");
    }

    // Native JNI bindings to libnative-lib.so (names & signatures must match libnative-lib.so)
    private native void nativeCamButton(int button, int value);
    private native void nativeDestroy();
    public native void nativeExpBiasInfo(float min, float max, float step, float current);
    public native void nativeExpTimeInfo(float min, float max, float current, boolean manual);
    public native void nativeFocusDistance(int manual, float normalized);
    public static native double nativeGetTimeStamp();
    private native void nativeInitialize(long id0, long id1, String deviceName, String appVersion);
    public native void nativeIsoInfo(int min, int max, int current, boolean manual);
    public native boolean nativeSend(ByteBuffer buffer, int offset, int size, double timestampSec);
    private native void nativeSetCameraList(String[] cameras, int selectedIndex);
    private native void nativeSetGain(int gain);
    private native void nativeSetMic(int deviceId);
    private native void nativeSetPasscode(String passcode);
    private native void nativeSetSizes(boolean reset, int[] widths, int[] heights, int[] fpsList);
    public native void nativeStart(LocalService service);
    public native void nativeStop();
    public native void nativeWBInfo(int min, int max, int current, boolean manual);
    public native boolean nativeWaitForVideoAck();

    private final Object stateLock = new Object();
    private int streamState = 0; // 0 = stopped, 1 = starting, 2 = running, 3 = configured

    private RenderThread renderThread;
    private MediaCodec mediaCodec;
    private EglInputSurface eglInputSurface;

    public boolean flashAvailable;
    public boolean flashEnabled;
    public boolean isFlipped;

    public Size captureSize = new Size(1280, 720);
    public Size encodeSize = new Size(1280, 720);
    public int targetFps = 30;
    public int requestedFps = 30;
    public String videoMimeType = "video/avc";

    private ConnectivityManager connectivityManager;
    private boolean nativeStarted;
    private FirebaseAnalytics firebaseAnalytics;
    private boolean firstConnectionLogged;
    private long streamStartTimeMs;

    public int sensorTransformRotation;
    public int currentCameraIndex;
    private Bitmap watermarkBitmap;
    private Bitmap cameraOffBitmap;
    private CameraCharacteristics cameraCharacteristics;
    public boolean serviceRunning;
    public boolean aeAwLocked;
    public int zoomLevel;

    private NsdManager nsdManager;
    private NsdManager.RegistrationListener nsdRegistrationListener;

    public boolean manualFocus;
    public Float currentFocusDistance;
    public boolean manualWb;
    public boolean manualAe;
    public Long currentExposureTime;
    public Integer currentIso;
    public int manualWbKelvin = 3500;
    public int exposureBias;
    public boolean isUnbound;
    public boolean manualAeSupported;
    private int batteryLevel;

    private CameraManager cameraManager;
    private AudioManager audioManager;
    private int btAudioDeviceId;
    public ArrayList<CameraInfo> cameraList = new ArrayList<>();
    private int[] supportedWidths = new int[0];
    private int[] supportedHeights = new int[0];
    private int[] supportedFps = new int[0];

    private final ColorSpaceTransform identityColorTransform;
    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private Surface previewSurface;
    public Size previewSize;
    private CaptureRequest.Builder previewRequestBuilder;

    private HandlerThread cameraThread;
    private Handler cameraHandler;
    private HandlerThread serviceThread;
    private Handler serviceHandler;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private long minFrameDurationNs = 33333333L;

    private Semaphore cameraOpenCloseLock = new Semaphore(1);
    public MainActivity activity;
    private BroadcastReceiver batteryReceiver;
    private final LocalBinder binder = new LocalBinder();
    public AutoFitTextureView textureView;
    private boolean waitingForFirstFrame;

    private final Comparator<Size> sizeAreaComparator = (a, b) ->
            Long.signum((long) a.getWidth() * a.getHeight() - (long) b.getWidth() * b.getHeight());

    private final CameraDevice.StateCallback cameraStateCallback = new CameraDevice.StateCallback() {
        @Override
        public void onOpened(@NonNull CameraDevice camera) {
            cameraDevice = camera;
            if (!serviceRunning) {
                cameraOpenCloseLock.release();
                return;
            }
            if (activity != null) {
                activity.runOnUiThread(() -> activity.showCameraPreview(true));
            }
            if (textureView != null && serviceHandler != null) {
                serviceHandler.post(() -> startEncodingSession());
            } else {
                cameraOpenCloseLock.release();
            }
        }

        @Override
        public void onDisconnected(@NonNull CameraDevice camera) {
            cameraOpenCloseLock.release();
            if (serviceHandler != null) {
                serviceHandler.post(() -> closeCamera());
            }
        }

        @Override
        public void onError(@NonNull CameraDevice camera, int error) {
            Log.e(TAG, "CameraDevice error: " + error);
            cameraOpenCloseLock.release();
            stopSelf();
        }
    };

    private final ConnectivityManager.NetworkCallback networkCallback = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onAvailable(@NonNull Network network) {
            mainHandler.post(() -> {
                if (activity != null) {
                    activity.updateConnectionStatus();
                }
            });
        }
    };

    private final Runnable telemetryRunnable = new Runnable() {
        @Override
        public void run() {
            mainHandler.postDelayed(this, 1000L);
            if (isConnected && MainActivity.isProVersion) {
                if (currentIso != null && cameraCaps.isoMax > 0) {
                    nativeIsoInfo(cameraCaps.isoMin, cameraCaps.isoMax, currentIso, manualAe);
                }
                if (currentExposureTime != null && cameraCaps.expTimeMax > 0.0f) {
                    float sec = Math.max(Math.min(currentExposureTime / 1.0E9f, cameraCaps.expTimeMax), cameraCaps.expTimeMin);
                    nativeExpTimeInfo(cameraCaps.expTimeMin, cameraCaps.expTimeMax, sec, manualAe);
                }
                if (cameraCaps.expBiasMin != 0 || cameraCaps.expBiasMax != 0) {
                    float step = cameraCaps.expBiasStep;
                    nativeExpBiasInfo(cameraCaps.expBiasMin * step, cameraCaps.expBiasMax * step, step, exposureBias * step);
                }
                if (cameraCaps.wbMax > cameraCaps.wbMin) {
                    nativeWBInfo(cameraCaps.wbMin, cameraCaps.wbMax, manualWb ? manualWbKelvin : -1, manualWb);
                }
                float normFocus = getNormalizedFocusDistance();
                if (normFocus >= 0.0f) {
                    nativeFocusDistance(manualFocus ? 1 : 0, normFocus);
                }
            }
        }
    };

    private final Runnable idleCloseRunnable = () -> {
        if (isUnbound && !isConnected) {
            sendBroadcast(new Intent(ACTION_CLOSE));
        }
    };

    public LocalService() {
        Rational zero = new Rational(0, 1);
        Rational one = new Rational(1, 1);
        identityColorTransform = new ColorSpaceTransform(new Rational[]{
                one, zero, zero,
                zero, one, zero,
                zero, zero, one
        });
    }

    private static float aspectRatioDiff(Size a, Size b) {
        float r1 = (float) a.getWidth() / (float) a.getHeight();
        float r2 = (float) b.getWidth() / (float) b.getHeight();
        return Math.min(Math.abs(r1 - r2), Math.abs(r1 - (1.0f / r2)));
    }

    private static void sleepQuietly(int ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    private static boolean containsInt(int[] arr, int value) {
        if (arr == null) return false;
        for (int v : arr) {
            if (v == value) return true;
        }
        return false;
    }

    public static RggbChannelVector kelvinToRggb(int kelvin) {
        float temp = kelvin / 100.0f;
        float r;
        if (temp > 66.0f) {
            r = (float) (Math.pow(temp - 60.0f, -0.1332047592) * 329.698727446);
            r = Math.max(0.0f, Math.min(255.0f, r));
        } else {
            r = 255.0f;
        }
        float g = (float) (temp <= 66.0f
                ? (Math.log(temp) * 99.4708025861) - 161.1195681661
                : Math.pow(temp - 60.0f, -0.0755148492) * 288.1221695283);
        g = Math.max(0.0f, Math.min(255.0f, g));
        float b = 0.0f;
        if (temp >= 66.0f) {
            b = 255.0f;
        } else if (temp > 19.0f) {
            b = (float) ((Math.log(temp - 10.0f) * 138.5177312231) - 305.0447927307);
            b = Math.max(0.0f, Math.min(255.0f, b));
        }
        float gn = g / 255.0f;
        return new RggbChannelVector((r / 255.0f) * 2.0f, gn, gn, (b / 255.0f) * 2.0f);
    }

    public int getStreamState() {
        synchronized (stateLock) {
            return streamState;
        }
    }

    public synchronized void setStreamState(int state) {
        synchronized (stateLock) {
            streamState = state;
        }
    }

    private void logEvent(String event, Bundle params) {
        try {
            if (firebaseAnalytics != null) {
                firebaseAnalytics.logEvent(event, params);
            }
        } catch (Exception ignored) {
        }
    }

    // --- JNI Callbacks invoked from libnative-lib.so (must keep names a..g and signatures) ---

    public void a(final int codecType, final int width, final int height, final int fps, final int connType, final int clientVer) {
        if (serviceHandler == null) return;
        serviceHandler.post(() -> {
            if (!serviceRunning) return;
            isConnected = true;
            if (activity != null) {
                activity.runOnUiThread(() -> activity.onClientConnected(connType, clientVer));
            }
            try {
                stopRenderThread();
                encodeSize = new Size(width, height);
                requestedFps = fps;
                videoMimeType = (codecType == 2) ? "video/hevc" : "video/avc";
                startEncodingSession();
            } catch (IllegalStateException e) {
                Log.e(TAG, "Error starting stream", e);
                stopSelf();
            }
            Bundle bundle = new Bundle();
            bundle.putInt("type", connType);
            bundle.putInt("version", clientVer);
            logEvent("start", bundle);
            streamStartTimeMs = System.currentTimeMillis();
        });
    }

    public void b() {
        if (serviceHandler == null) return;
        serviceHandler.post(() -> {
            if (!serviceRunning) return;
            if (streamStartTimeMs != 0) {
                if (System.currentTimeMillis() - streamStartTimeMs > 5000) {
                    logEvent("connection_ok", null);
                }
                streamStartTimeMs = 0L;
                if (!firstConnectionLogged) {
                    firstConnectionLogged = true;
                    logEvent("first_connection", null);
                    PreferenceManager.getDefaultSharedPreferences(this)
                            .edit().putBoolean("first_connection", true).apply();
                }
            }
            isConnected = false;
            stopRenderThread();
            if (!isUnbound) {
                startEncodingSession();
            }
            if (activity != null) {
                activity.runOnUiThread(() -> activity.onClientDisconnected());
            }
            mainHandler.removeCallbacks(idleCloseRunnable);
            mainHandler.postDelayed(idleCloseRunnable, 20000L);
        });
    }

    public void c(String code) {
        Bundle bundle = new Bundle();
        bundle.putString("code", code);
        logEvent("craa", bundle);
        Log.w(TAG, "Native trace code: " + code);
    }

    public void d(int cmd, int val) {
        switch (cmd) {
            case 1:
                if (serviceHandler != null) serviceHandler.post(this::toggleAeAwLock);
                break;
            case 2:
                if (serviceHandler != null) serviceHandler.post(this::toggleTorch);
                break;
            case 3:
                if (serviceHandler != null) serviceHandler.post(this::toggleFlip);
                break;
            case 4:
                if (serviceHandler != null) serviceHandler.post(() -> setZoom(val));
                break;
            case 5:
                switchToNextCamera();
                break;
            case 6:
                setIso(val);
                break;
            case 7:
                setExposureTime(val);
                break;
            case 8:
                if (MainActivity.isProVersion && serviceHandler != null && cameraCaps.expBiasStep > 0.0f) {
                    int stepIndex = (int) ((val / 1000.0f) / cameraCaps.expBiasStep);
                    serviceHandler.post(() -> setExposureBiasSteps(stepIndex));
                }
                break;
            case 9:
                setWhiteBalance(val);
                break;
            case 10:
                mainHandler.post(() -> {
                    if (micState != 1) {
                        setMicEnabled(micState == 3);
                        if (activity != null) {
                            activity.runOnUiThread(() -> activity.updateMicButton(micState == 2));
                        }
                    }
                });
                break;
            case 11:
                sendBroadcast(new Intent(ACTION_CLOSE));
                break;
            case 14:
                if (serviceHandler != null) serviceHandler.post(() -> selectCamera(val));
                break;
        }
    }

    public void e(float x, float y, boolean unlock) {
        if (serviceHandler != null) {
            serviceHandler.post(() -> handleTapFocus(x, y, unlock));
        }
    }

    public void f() {
        if (activity != null) {
            activity.showToast(Toast.LENGTH_LONG, "Access denied");
        }
    }

    public void g(int flags, float distance) {
        float target = ((flags & 1) == 0) ? -1.0f : distance;
        if (serviceHandler != null) {
            serviceHandler.post(() -> setManualFocusNormalized(target));
        }
    }

    // --- Public controls used by MainActivity ---

    public void setTextureView(AutoFitTextureView view) {
        if (serviceHandler != null) {
            serviceHandler.post(() -> {
                if (view != textureView) {
                    stopRenderThread();
                    textureView = view;
                    if (view != null) {
                        startEncodingSession();
                    }
                }
            });
        }
    }

    public void switchToNextCamera() {
        if (serviceRunning && getStreamState() == 2 && cameraList.size() >= 2 && serviceHandler != null) {
            serviceHandler.post(() -> selectCamera((currentCameraIndex + 1) % cameraList.size()));
        }
    }

    public void toggleTorch() {
        if (previewRequestBuilder != null && getStreamState() == 2) {
            flashEnabled = !flashEnabled;
            previewRequestBuilder.set(CaptureRequest.FLASH_MODE,
                    flashEnabled ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
            updateRepeatingRequest();
            notifyTorchState();
        }
    }

    public void toggleFlip() {
        isFlipped = !isFlipped;
        if (activity != null && previewSize != null) {
            activity.runOnUiThread(() -> activity.updatePreviewLayout(encodeSize, isFlipped));
        }
    }

    public void toggleAeAwLock() {
        if (previewRequestBuilder != null && getStreamState() == 2) {
            aeAwLocked = !aeAwLocked;
            previewRequestBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_CANCEL);
            updateRepeatingRequest();
            previewRequestBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE);
            updateRepeatingRequest();
            previewRequestBuilder.set(CaptureRequest.CONTROL_AE_LOCK, aeAwLocked);
            previewRequestBuilder.set(CaptureRequest.CONTROL_AWB_LOCK, aeAwLocked);
            updateRepeatingRequest();
            notifyAeLockState();
        }
    }

    public void setZoom(int zoomPercent) {
        if (previewRequestBuilder != null && getStreamState() == 2) {
            applyZoomToRequest(zoomPercent);
            updateRepeatingRequest();
            zoomLevel = zoomPercent;
            notifyZoomState(zoomPercent);
        }
    }

    public void setIso(int iso) {
        if (serviceHandler == null) return;
        serviceHandler.post(() -> {
            if (previewRequestBuilder == null || getStreamState() != 2) return;
            if (iso < 0) {
                manualAe = false;
                previewRequestBuilder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
                previewRequestBuilder.set(CaptureRequest.CONTROL_AE_LOCK, Boolean.FALSE);
            } else if (manualAeSupported) {
                manualAe = true;
                previewRequestBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE);
                previewRequestBuilder.set(CaptureRequest.CONTROL_AWB_LOCK, Boolean.FALSE);
                updateRepeatingRequest();
                previewRequestBuilder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF);
                applyManualExposure(iso, currentExposureTime);
            }
            updateRepeatingRequest();
        });
    }

    public void setExposureTime(int exposureNs) {
        if (serviceHandler == null) return;
        serviceHandler.post(() -> {
            if (previewRequestBuilder == null || getStreamState() != 2) return;
            if (exposureNs < 0) {
                manualAe = false;
                previewRequestBuilder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
                previewRequestBuilder.set(CaptureRequest.CONTROL_AE_LOCK, Boolean.FALSE);
            } else if (manualAeSupported) {
                manualAe = true;
                previewRequestBuilder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF);
                long clamped = (long) Math.min(exposureNs, cameraCaps.expTimeMax * 1.0E9f);
                applyManualExposure(currentIso, clamped);
            }
            updateRepeatingRequest();
        });
    }

    public void setExposureBiasSteps(int steps) {
        if (previewRequestBuilder == null || getStreamState() != 2 || cameraCharacteristics == null) return;
        Integer aeMode = previewRequestBuilder.get(CaptureRequest.CONTROL_AE_MODE);
        if (aeMode != null && aeMode == CaptureRequest.CONTROL_AE_MODE_OFF) return;
        Range<Integer> range = cameraCharacteristics.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
        if (range == null) return;
        exposureBias = Math.max(range.getLower(), Math.min(steps, range.getUpper()));
        Integer current = previewRequestBuilder.get(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION);
        if (current == null || exposureBias != current) {
            previewRequestBuilder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, exposureBias);
            updateRepeatingRequest();
        }
    }

    public void setWhiteBalance(int kelvin) {
        if (serviceHandler == null) return;
        serviceHandler.post(() -> {
            if (previewRequestBuilder == null || getStreamState() != 2) return;
            if (kelvin < 0) {
                manualWb = false;
                previewRequestBuilder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO);
                previewRequestBuilder.set(CaptureRequest.CONTROL_AWB_LOCK, Boolean.FALSE);
            } else if (cameraCaps.wbMax > cameraCaps.wbMin) {
                manualWb = true;
                manualWbKelvin = Math.min(Math.max(kelvin, (int) cameraCaps.wbMin), (int) cameraCaps.wbMax);
                previewRequestBuilder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF);
                previewRequestBuilder.set(CaptureRequest.COLOR_CORRECTION_MODE, CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX);
                previewRequestBuilder.set(CaptureRequest.COLOR_CORRECTION_GAINS, kelvinToRggb(manualWbKelvin));
                previewRequestBuilder.set(CaptureRequest.COLOR_CORRECTION_TRANSFORM, identityColorTransform);
            }
            updateRepeatingRequest();
        });
    }

    public void setManualFocusNormalized(float normalized) {
        if (previewRequestBuilder == null || getStreamState() != 2) return;
        if (normalized >= 0.0f) {
            float dist = (1.0f - normalized) * cameraCaps.minFocusDistance;
            manualFocus = true;
            previewRequestBuilder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF);
            previewRequestBuilder.set(CaptureRequest.LENS_FOCUS_DISTANCE, dist);
        } else if (isAfModeSupported(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)) {
            manualFocus = false;
            previewRequestBuilder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO);
        } else {
            manualFocus = false;
            previewRequestBuilder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO);
        }
        updateRepeatingRequest();
    }

    public void setMicEnabled(boolean enabled) {
        if (micState != 1) {
            micState = enabled ? 2 : 3;
            nativeSetMic(enabled ? btAudioDeviceId : -1);
            if (MainActivity.isProVersion) {
                nativeCamButton(10, enabled ? 1 : 0);
            }
        }
    }

    public float getNormalizedFocusDistance() {
        if (currentFocusDistance == null || cameraCaps.minFocusDistance <= 0.0f) {
            return -1.0f;
        }
        return 1.0f - (currentFocusDistance / cameraCaps.minFocusDistance);
    }

    public void updateSensorRotation() {
        if (cameraCharacteristics == null) return;
        int rot = ORIENTATIONS.get(displayRotation);
        Integer sensorOrient = cameraCharacteristics.get(CameraCharacteristics.SENSOR_ORIENTATION);
        int orient = (sensorOrient != null) ? sensorOrient : 0;
        Integer facing = cameraCharacteristics.get(CameraCharacteristics.LENS_FACING);
        if (facing != null && facing == CameraCharacteristics.LENS_FACING_FRONT) {
            orient = -orient;
        }
        sensorTransformRotation = (orient - rot) % 360;
        if (serviceHandler != null) {
            serviceHandler.post(() -> {
                if (activity != null && previewSize != null) {
                    activity.runOnUiThread(() -> activity.updatePreviewLayout(encodeSize, isFlipped));
                }
            });
        }
    }

    private void handleTapFocus(float x, float y, boolean unlock) {
        if (previewRequestBuilder == null || getStreamState() != 2 || cameraCharacteristics == null) return;
        if (!unlock) {
            if (!isAfModeSupported(CaptureRequest.CONTROL_AF_MODE_AUTO)) return;
            previewRequestBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_CANCEL);
            updateRepeatingRequest();
            previewRequestBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE);
            updateRepeatingRequest();
            previewRequestBuilder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO);
            previewRequestBuilder.set(CaptureRequest.CONTROL_AE_LOCK, Boolean.FALSE);
            previewRequestBuilder.set(CaptureRequest.CONTROL_AWB_LOCK, Boolean.FALSE);

            Rect activeRect = cameraCharacteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
            Rect cropRect = previewRequestBuilder.get(CaptureRequest.SCALER_CROP_REGION);
            if (activeRect == null) return;
            if (cropRect == null) cropRect = activeRect;

            manualFocus = true;
            float fx = (sensorTransformRotation == 0) ? y : x;
            float fy = (sensorTransformRotation == 0) ? (1.0f - x) : y;
            int cx = cropRect.left + (int) (fx * cropRect.width());
            int cy = cropRect.top + (int) (fy * cropRect.height());
            int hw = cropRect.width() / 16;
            int hh = cropRect.height() / 16;
            Rect meterRect = new Rect(cx - hw, cy - hh, cx + hw, cy + hh);
            if (meterRect.left < activeRect.left) meterRect.offsetTo(activeRect.left, meterRect.top);
            if (meterRect.right > activeRect.right) meterRect.offsetTo(activeRect.right - meterRect.width(), meterRect.top);
            if (meterRect.top < activeRect.top) meterRect.offsetTo(meterRect.left, activeRect.top);
            if (meterRect.bottom > activeRect.bottom) meterRect.offsetTo(meterRect.left, activeRect.bottom - meterRect.height());

            boolean regionSet = false;
            Integer maxAf = cameraCharacteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF);
            if (maxAf != null && maxAf > 0) {
                previewRequestBuilder.set(CaptureRequest.CONTROL_AF_REGIONS,
                        new MeteringRectangle[]{new MeteringRectangle(meterRect, 1000)});
                regionSet = true;
            }
            Integer maxAe = cameraCharacteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE);
            if (maxAe != null && maxAe > 0) {
                previewRequestBuilder.set(CaptureRequest.CONTROL_AE_REGIONS,
                        new MeteringRectangle[]{new MeteringRectangle(meterRect, 1000)});
                regionSet = true;
            }
            if (regionSet) updateRepeatingRequest();

            previewRequestBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE);
            updateRepeatingRequest();
            previewRequestBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START);
            try {
                if (captureSession != null) {
                    captureSession.capture(previewRequestBuilder.build(), null, null);
                }
            } catch (Exception ignored) {
            }
            previewRequestBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE);
            updateRepeatingRequest();
            previewRequestBuilder.set(CaptureRequest.CONTROL_AE_LOCK, Boolean.TRUE);
            previewRequestBuilder.set(CaptureRequest.CONTROL_AWB_LOCK, Boolean.TRUE);
            manualAe = true;
            updateRepeatingRequest();
            if (activity != null) {
                activity.runOnUiThread(() -> activity.showFocusIndicator(false, x, y));
            }
        } else if (isAfModeSupported(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)) {
            manualFocus = false;
            manualAe = false;
            previewRequestBuilder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO);
            previewRequestBuilder.set(CaptureRequest.CONTROL_AE_LOCK, Boolean.FALSE);
            previewRequestBuilder.set(CaptureRequest.CONTROL_AWB_LOCK, Boolean.FALSE);
            updateRepeatingRequest();
            if (activity != null) {
                activity.runOnUiThread(() -> activity.showFocusIndicator(true, x, y));
            }
        }
    }

    // --- Camera & Encoding Lifecycle ---

    public void selectCamera(int index) {
        if (index < 0 || index >= cameraList.size() || !serviceRunning || getStreamState() != 2 || isUnbound) {
            return;
        }
        if (index == currentCameraIndex && isConnected) {
            return;
        }
        if (activity != null) {
            activity.runOnUiThread(() -> activity.setCameraSwitchEnabled(false));
        }
        try {
            closeCamera();
            currentCameraIndex = index;
            manualFocus = false;
            currentFocusDistance = null;
            manualWb = false;
            manualAe = false;
            currentExposureTime = null;
            currentIso = null;
            manualWbKelvin = 3500;
            exposureBias = 0;
            previewRequestBuilder = null;
            PreferenceManager.getDefaultSharedPreferences(this)
                    .edit().putString("prefCameraIdx", String.valueOf(currentCameraIndex)).apply();
            openCamera();
        } catch (IllegalStateException e) {
            Log.e(TAG, "selectCamera error", e);
            stopSelf();
        }
        if (activity != null) {
            CameraInfo info = cameraList.get(currentCameraIndex);
            activity.showToast(Toast.LENGTH_SHORT,
                    info.id.equals("-1") ? "Camera disabled" : "Camera " + info.name);
        }
    }

    public void openCamera() {
        cameraCaps.reset();
        manualAeSupported = false;
        flashAvailable = false;
        if (cameraList.isEmpty()) return;

        CameraInfo cam = cameraList.get(currentCameraIndex);
        if (cam.id.equals("-1")) {
            if (activity != null) {
                activity.runOnUiThread(() -> activity.showCameraPreview(false));
            }
            closeCamera();
            try {
                if (!cameraOpenCloseLock.tryAcquire(2500L, TimeUnit.MILLISECONDS)) {
                    return;
                }
                publishSupportedSizes();
                startEncodingSession();
            } catch (InterruptedException ignored) {
            }
            return;
        }

        if (!serviceRunning || (!isConnected && isUnbound)) {
            return;
        }
        try {
            if (!cameraOpenCloseLock.tryAcquire(2500L, TimeUnit.MILLISECONDS)) {
                throw new RuntimeException("Time out waiting to lock camera opening.");
            }
            if (activity != null) {
                activity.runOnUiThread(() -> activity.setTorchButtonVisible(false));
            }
            stopRenderThread();
            if (cameraDevice != null) {
                cameraDevice.close();
                cameraDevice = null;
            }
            String charId = cam.facing.equals("-1") ? cam.id : cam.facing;
            cameraCharacteristics = cameraManager.getCameraCharacteristics(charId);

            Boolean hasFlash = cameraCharacteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
            if (hasFlash != null && hasFlash) {
                flashAvailable = true;
            } else {
                flashAvailable = false;
                flashEnabled = false;
                notifyTorchState();
            }

            int[] aeModes = cameraCharacteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES);
            if (containsInt(aeModes, CaptureRequest.CONTROL_AE_MODE_OFF)) {
                manualAeSupported = true;
            }
            if (manualAeSupported) {
                Range<Integer> isoRange = cameraCharacteristics.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
                if (isoRange != null) {
                    cameraCaps.isoMin = isoRange.getLower();
                    cameraCaps.isoMax = isoRange.getUpper();
                }
                Range<Long> expRange = cameraCharacteristics.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE);
                if (expRange != null) {
                    cameraCaps.expTimeMin = Math.max(expRange.getLower() / 1.0E9f, 0.001f);
                    cameraCaps.expTimeMax = Math.min(expRange.getUpper() / 1.0E9f, 0.06666667f);
                }
                Rational step = cameraCharacteristics.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP);
                if (step != null) {
                    cameraCaps.expBiasStep = step.floatValue();
                }
                Range<Integer> compRange = cameraCharacteristics.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
                if (compRange != null) {
                    cameraCaps.expBiasMin = compRange.getLower();
                    cameraCaps.expBiasMax = compRange.getUpper();
                }
            }

            int[] awbModes = cameraCharacteristics.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES);
            if (containsInt(awbModes, CaptureRequest.CONTROL_AWB_MODE_OFF)) {
                cameraCaps.wbMax = 10000;
            }

            int[] caps = cameraCharacteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
            boolean manualSensor = caps != null && IntStream.of(caps)
                    .anyMatch(c -> c == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR);
            Float minFocus = cameraCharacteristics.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
            if (manualSensor && minFocus != null) {
                cameraCaps.minFocusDistance = minFocus;
            }

            publishSupportedSizes();
            cameraManager.openCamera(cam.id, cameraStateCallback, cameraHandler);
        } catch (CameraAccessException e) {
            if (activity != null) {
                activity.showToast(Toast.LENGTH_SHORT, "Cannot access the camera.");
            }
            cameraOpenCloseLock.release();
            stopSelf();
        } catch (SecurityException e) {
            cameraOpenCloseLock.release();
            if (activity != null) {
                activity.runOnUiThread(() -> activity.showCameraPreview(false));
            }
        } catch (Exception e) {
            Log.e(TAG, "openCamera failed", e);
            cameraOpenCloseLock.release();
            if (activity != null) {
                activity.showToast(Toast.LENGTH_SHORT, getString(R.string.camera_error));
            }
        }
    }

    public void closeCamera() {
        if (activity != null) {
            activity.runOnUiThread(() -> activity.setTorchButtonVisible(false));
        }
        try {
            if (!cameraOpenCloseLock.tryAcquire(7000L, TimeUnit.MILLISECONDS)) {
                stopSelf();
                return;
            }
            stopRenderThread();
            if (cameraDevice != null) {
                cameraDevice.close();
                cameraDevice = null;
            }
            cameraOpenCloseLock.release();
        } catch (InterruptedException ignored) {
        }
    }

    private void releaseEncodingResources() {
        setStreamState(0);
        waitingForFirstFrame = false;
        if (captureSession != null) {
            try {
                captureSession.stopRepeating();
                captureSession = null;
                sleepQuietly(60);
            } catch (Exception ignored) {
            }
        }
        if (mediaCodec != null) {
            try {
                mediaCodec.stop();
            } catch (Exception ignored) {
            }
            mediaCodec.release();
            mediaCodec = null;
        }
        if (eglInputSurface != null) {
            eglInputSurface.release();
            eglInputSurface = null;
        }
        if (previewSurface != null) {
            previewSurface.release();
            previewSurface = null;
        }
    }

    private void stopRenderThread() {
        setStreamState(0);
        if (renderThread != null) {
            try {
                renderThread.join(15000L);
            } catch (InterruptedException ignored) {
            }
            renderThread = null;
        }
    }

    private void startEncodingSession() {
        setStreamState(1);
        if (cameraCharacteristics != null) {
            StreamConfigurationMap map = cameraCharacteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) {
                cameraOpenCloseLock.release();
                releaseEncodingResources();
                return;
            }
            Size[] outputSizes = map.getOutputSizes(SurfaceTexture.class);
            if (outputSizes == null || outputSizes.length == 0) {
                cameraOpenCloseLock.release();
                releaseEncodingResources();
                return;
            }
            Size chosen = chooseOptimalSize(outputSizes, encodeSize);
            captureSize = chosen;
            if (textureView != null) {
                Size viewSize = new Size(textureView.getWidth(), textureView.getHeight());
                Arrays.sort(outputSizes, sizeAreaComparator);
                Size bestPreview = chosen;
                for (Size candidate : outputSizes) {
                    if (Math.abs(candidate.getWidth() - viewSize.getWidth()) < Math.abs(bestPreview.getWidth() - viewSize.getWidth())
                            && aspectRatioDiff(chosen, candidate) <= 0.01
                            && candidate.getWidth() <= 1280) {
                        bestPreview = candidate;
                    }
                }
                previewSize = bestPreview;
            } else {
                previewSize = chosen;
            }

            int maxFps = 30;
            for (int i = 0; i < supportedWidths.length; i++) {
                if (supportedWidths[i] == captureSize.getWidth()
                        && supportedHeights[i] == captureSize.getHeight()
                        && supportedFps[i] > maxFps) {
                    maxFps = supportedFps[i];
                }
            }
            targetFps = Math.min(requestedFps, maxFps);
            minFrameDurationNs = map.getOutputStallDuration(SurfaceTexture.class, captureSize)
                    + map.getOutputMinFrameDuration(SurfaceTexture.class, captureSize);
        }

        boolean cameraDisabled = !cameraList.isEmpty() && cameraList.get(currentCameraIndex).id.equals("-1");
        try {
            mediaCodec = MediaCodec.createEncoderByType(videoMimeType);
            mediaCodec.setCallback(new MediaCodec.Callback() {
                @Override
                public void onInputBufferAvailable(@NonNull MediaCodec codec, int index) {
                }

                @Override
                public void onOutputBufferAvailable(@NonNull MediaCodec codec, int index, @NonNull MediaCodec.BufferInfo info) {
                    try {
                        if (getStreamState() == 2) {
                            ByteBuffer buf = codec.getOutputBuffer(index);
                            if (info.size > 0 && buf != null) {
                                nativeSend(buf, info.offset, info.size, info.presentationTimeUs / 1000000.0);
                            }
                        }
                        codec.releaseOutputBuffer(index, false);
                    } catch (Exception e) {
                        Log.e(TAG, "MediaCodec output error", e);
                    }
                }

                @Override
                public void onError(@NonNull MediaCodec codec, @NonNull MediaCodec.CodecException e) {
                    if (e.getErrorCode() == 1101) {
                        stopSelf();
                    } else {
                        Log.e(TAG, "MediaCodec error: " + e.getErrorCode());
                    }
                }

                @Override
                public void onOutputFormatChanged(@NonNull MediaCodec codec, @NonNull MediaFormat format) {
                }
            });

            MediaFormat format = MediaFormat.createVideoFormat(videoMimeType, encodeSize.getWidth(), encodeSize.getHeight());
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);

            int[][] bitrateTable = {
                    {3840, 2160, 16000000}, {2560, 1440, 10000000}, {1920, 1080, 6894720},
                    {1280, 960, 4300000}, {1280, 720, 3628800}, {960, 540, 2200000},
                    {640, 480, 1612800}, {640, 360, 1400000}
            };
            int bitrate = (int) ((encodeSize.getWidth() * 2.7 * encodeSize.getHeight()) + 1500000.0);
            for (int[] row : bitrateTable) {
                if (row[0] == encodeSize.getWidth() && row[1] == encodeSize.getHeight()) {
                    bitrate = row[2];
                    break;
                }
            }
            if (MainActivity.isProVersion) {
                bitrate = (bitrate * 10) / 9;
            }
            if (targetFps > 40) {
                bitrate = (bitrate * 3) / 2;
            }
            if ("video/hevc".equals(videoMimeType)) {
                bitrate = (bitrate * 4) / 5;
                if (Build.VERSION.SDK_INT >= 27) {
                    format.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.HEVCProfileMain);
                    format.setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel41);
                }
            }
            format.setInteger(MediaFormat.KEY_BIT_RATE, Math.min(bitrate, 16000000));
            format.setInteger(MediaFormat.KEY_FRAME_RATE, targetFps);
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 15);
            format.setInteger(MediaFormat.KEY_PRIORITY, 0);

            mediaCodec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            eglInputSurface = new EglInputSurface(mediaCodec.createInputSurface());
            renderThread = new RenderThread(cameraDisabled);
            waitingForFirstFrame = !cameraDisabled;
            renderThread.start();

            for (int i = 0; waitingForFirstFrame && i < 40 && serviceRunning; i++) {
                sleepQuietly(50);
            }
        } catch (Exception e) {
            Log.e(TAG, "startEncodingSession failed", e);
            cameraOpenCloseLock.release();
            releaseEncodingResources();
        }
    }

    private boolean createCaptureSession(SurfaceTexture encoderSurfaceTexture) {
        if (cameraDevice == null || previewSize == null || !serviceRunning) {
            return false;
        }
        try {
            int aeMode = CaptureRequest.CONTROL_AE_MODE_ON;
            if (previewRequestBuilder != null && manualAeSupported) {
                Integer prev = previewRequestBuilder.get(CaptureRequest.CONTROL_AE_MODE);
                if (prev != null) aeMode = prev;
            }
            aeAwLocked = false;
            previewRequestBuilder = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
            previewRequestBuilder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
            previewRequestBuilder.set(CaptureRequest.CONTROL_AE_MODE, aeMode);

            if (MainActivity.isProVersion) {
                if (aeMode == CaptureRequest.CONTROL_AE_MODE_OFF) {
                    applyManualExposure(currentIso, currentExposureTime);
                } else {
                    previewRequestBuilder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, exposureBias);
                }
            }

            manualWb = manualWb && MainActivity.isProVersion && (cameraCaps.wbMax > cameraCaps.wbMin);
            if (manualWb) {
                previewRequestBuilder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF);
                previewRequestBuilder.set(CaptureRequest.COLOR_CORRECTION_MODE, CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX);
                previewRequestBuilder.set(CaptureRequest.COLOR_CORRECTION_GAINS, kelvinToRggb(manualWbKelvin));
            } else {
                previewRequestBuilder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO);
            }

            if (MainActivity.isProVersion && manualFocus && currentFocusDistance != null) {
                previewRequestBuilder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF);
                previewRequestBuilder.set(CaptureRequest.LENS_FOCUS_DISTANCE, currentFocusDistance);
            } else if (isAfModeSupported(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)) {
                previewRequestBuilder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO);
            } else if (isAfModeSupported(CaptureRequest.CONTROL_AF_MODE_AUTO)) {
                previewRequestBuilder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO);
            }

            if (flashEnabled) {
                previewRequestBuilder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH);
            }
            applyZoomToRequest(zoomLevel);

            List<Surface> targets = new ArrayList<>();
            if (textureView != null && textureView.isAvailable()) {
                SurfaceTexture st = textureView.getSurfaceTexture();
                if (st != null) {
                    st.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
                    previewSurface = new Surface(st);
                    targets.add(previewSurface);
                    previewRequestBuilder.addTarget(previewSurface);
                }
            }
            if (isConnected && encoderSurfaceTexture != null) {
                Surface encSurface = new Surface(encoderSurfaceTexture);
                targets.add(encSurface);
                previewRequestBuilder.addTarget(encSurface);
            }

            Range<Integer>[] fpsRanges = cameraCharacteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
            if (fpsRanges != null && targetFps > 30) {
                for (Range<Integer> r : fpsRanges) {
                    if (r.getUpper() >= targetFps) {
                        previewRequestBuilder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, r);
                        break;
                    }
                }
            }

            if (targets.isEmpty() || cameraHandler == null) {
                return false;
            }

            CameraCaptureSession.StateCallback sessionCallback = new CameraCaptureSession.StateCallback() {
                @Override
                public void onConfigured(@NonNull CameraCaptureSession session) {
                    captureSession = session;
                    if (getStreamState() == 1) {
                        setStreamState(3);
                    }
                }

                @Override
                public void onConfigureFailed(@NonNull CameraCaptureSession session) {
                    setStreamState(0);
                }
            };

            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                cameraDevice.createCaptureSession(targets, sessionCallback, cameraHandler);
            } else {
                String physicalId = (currentCameraIndex < cameraList.size())
                        ? cameraList.get(currentCameraIndex).facing : "-1";
                List<OutputConfiguration> configs = new ArrayList<>();
                for (Surface s : targets) {
                    OutputConfiguration cfg = new OutputConfiguration(s);
                    if (!"-1".equals(physicalId)) {
                        cfg.setPhysicalCameraId(physicalId);
                    }
                    configs.add(cfg);
                }
                SessionConfiguration sessionConfig = new SessionConfiguration(
                        SessionConfiguration.SESSION_REGULAR,
                        configs,
                        command -> cameraHandler.post(command),
                        sessionCallback);
                cameraDevice.createCaptureSession(sessionConfig);
            }
            return true;
        } catch (Exception e) {
            Log.e(TAG, "createCaptureSession failed", e);
            return false;
        }
    }

    private void updateRepeatingRequest() {
        if (captureSession == null || previewRequestBuilder == null || getStreamState() != 2) return;
        try {
            captureSession.setRepeatingRequest(previewRequestBuilder.build(), new CameraCaptureSession.CaptureCallback() {
                @Override
                public void onCaptureCompleted(@NonNull CameraCaptureSession session,
                                               @NonNull CaptureRequest request,
                                               @NonNull TotalCaptureResult result) {
                    currentExposureTime = result.get(CaptureResult.SENSOR_EXPOSURE_TIME);
                    currentIso = result.get(CaptureResult.SENSOR_SENSITIVITY);
                    Float fd = result.get(CaptureResult.LENS_FOCUS_DISTANCE);
                    currentFocusDistance = (fd != null) ? Math.min(fd, cameraCaps.minFocusDistance) : null;
                }
            }, cameraHandler);
        } catch (Exception e) {
            Log.e(TAG, "setRepeatingRequest failed", e);
        }
    }

    private void applyManualExposure(Integer iso, Long exposureTimeNs) {
        if (cameraCharacteristics == null || previewRequestBuilder == null) return;
        Range<Integer> isoRange = cameraCharacteristics.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
        if (iso != null && isoRange != null) {
            previewRequestBuilder.set(CaptureRequest.SENSOR_SENSITIVITY,
                    Math.min(Math.max(iso, isoRange.getLower()), isoRange.getUpper()));
        }
        Range<Long> expRange = cameraCharacteristics.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE);
        if (exposureTimeNs != null && expRange != null) {
            previewRequestBuilder.set(CaptureRequest.SENSOR_EXPOSURE_TIME,
                    Math.min(Math.max(exposureTimeNs, expRange.getLower()), expRange.getUpper()));
        }
        previewRequestBuilder.set(CaptureRequest.SENSOR_FRAME_DURATION,
                Math.max(minFrameDurationNs, 1000000000L / targetFps));
    }

    private void applyZoomToRequest(int zoomPercent) {
        if (cameraCharacteristics == null || previewRequestBuilder == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Range<Float> range = cameraCharacteristics.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);
            if (range != null) {
                float lower = range.getLower();
                float ratio = lower + (((range.getUpper() - lower) * zoomPercent) / 100.0f);
                previewRequestBuilder.set(CaptureRequest.CONTROL_ZOOM_RATIO, ratio);
                return;
            }
        }
        Rect active = cameraCharacteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        Float maxZoom = cameraCharacteristics.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
        if (active == null || maxZoom == null) return;
        float zoom = Math.max(1.0f, Math.min(maxZoom, 1.0f + (((maxZoom - 1.0f) * zoomPercent) / 100.0f)));
        float inv = 1.0f / zoom;
        int dx = active.width() - Math.round(active.width() * inv);
        int dy = active.height() - Math.round(active.height() * inv);
        previewRequestBuilder.set(CaptureRequest.SCALER_CROP_REGION,
                new Rect(dx / 2, dy / 2, active.width() - (dx / 2), active.height() - (dy / 2)));
    }

    private boolean isAfModeSupported(int mode) {
        if (cameraCharacteristics == null) return false;
        return containsInt(cameraCharacteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES), mode);
    }

    private Size chooseOptimalSize(Size[] sizes, Size target) {
        Arrays.sort(sizes, sizeAreaComparator);
        Size fallback = sizes[0];
        for (Size s : sizes) {
            if (aspectRatioDiff(s, target) <= 0.01) {
                if ((long) s.getWidth() * s.getHeight() >= (long) target.getWidth() * target.getHeight()) {
                    return s;
                }
                if ((long) s.getWidth() * s.getHeight() >= (long) fallback.getWidth() * fallback.getHeight()) {
                    fallback = s;
                }
            }
        }
        return fallback;
    }

    private void publishSupportedSizes() {
        if (cameraList.isEmpty()) return;
        CameraInfo cam = cameraList.get(currentCameraIndex);
        if (cam.id.equals("-1")) {
            nativeSetSizes(false, new int[]{640, 1280}, new int[]{480, 720}, new int[]{30, 30});
            return;
        }
        try {
            String charId = cam.facing.equals("-1") ? cam.id : cam.facing;
            cameraCharacteristics = cameraManager.getCameraCharacteristics(charId);
            StreamConfigurationMap map = cameraCharacteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            List<VideoFormatSpec> matched = new ArrayList<>();
            if (map != null) {
                Size[] outputSizes = map.getOutputSizes(SurfaceTexture.class);
                if (outputSizes != null && supportedFormats != null) {
                    for (VideoFormatSpec spec : supportedFormats) {
                        if (MainActivity.isProVersion || spec.fps <= 30) {
                            Size opt = chooseOptimalSize(outputSizes, spec.toSize());
                            if ((opt.getWidth() == spec.width && opt.getHeight() == spec.height)
                                    || (opt.getHeight() == spec.width && opt.getWidth() == spec.height)) {
                                if ((spec.width >= spec.height && spec.width <= 2000) || MainActivity.isProVersion) {
                                    matched.add(spec);
                                }
                            }
                        }
                    }
                }
            }
            if (matched.isEmpty()) return;
            supportedWidths = new int[matched.size()];
            supportedHeights = new int[matched.size()];
            supportedFps = new int[matched.size()];
            int vgaIdx = 0;
            for (int i = 0; i < matched.size(); i++) {
                supportedWidths[i] = matched.get(i).width;
                supportedHeights[i] = matched.get(i).height;
                supportedFps[i] = matched.get(i).fps;
                if (supportedWidths[i] == 640 && supportedHeights[i] == 480) {
                    vgaIdx = i;
                }
            }
            if (vgaIdx > 0) {
                supportedWidths[vgaIdx] = supportedWidths[0];
                supportedHeights[vgaIdx] = supportedHeights[0];
                supportedWidths[0] = 640;
                supportedHeights[0] = 480;
            }
            nativeSetSizes(false, supportedWidths, supportedHeights, supportedFps);
        } catch (Exception e) {
            Log.e(TAG, "publishSupportedSizes failed", e);
        }
    }

    private void notifyBatteryLevel() {
        if (MainActivity.isProVersion) nativeCamButton(13, batteryLevel);
    }

    private void notifyAeLockState() {
        if (MainActivity.isProVersion) nativeCamButton(1, aeAwLocked ? 1 : 0);
    }

    private void notifyTorchState() {
        if (MainActivity.isProVersion) {
            int state = flashAvailable ? (flashEnabled ? 1 : 0) : 2;
            nativeCamButton(2, state);
        }
    }

    private void notifyZoomState(int z) {
        if (MainActivity.isProVersion) nativeCamButton(4, z);
    }

    private void syncProButtonStates() {
        if (!MainActivity.isProVersion) return;
        String[] names = new String[cameraList.size()];
        for (int i = 0; i < cameraList.size(); i++) {
            names[i] = cameraList.get(i).name;
        }
        nativeSetCameraList(names, currentCameraIndex);
        nativeCamButton(5, (Build.VERSION.SDK_INT < 30 || !isUnbound) ? 1 : 0);
        notifyTorchState();
        if (micState != 1) {
            nativeCamButton(10, micState == 2 ? 1 : 0);
        }
        notifyBatteryLevel();
        nativeCamButton(11, 1);
        if (!cameraList.isEmpty() && cameraList.get(currentCameraIndex).id.equals("-1")) return;
        notifyAeLockState();
        notifyZoomState(zoomLevel);
        nativeCamButton(3, 0);
        nativeCamButton(12, isAfModeSupported(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO) ? 1 : 0);
    }

    private void enumerateCameras(SharedPreferences prefs) {
        currentCameraIndex = Integer.parseInt(prefs.getString("prefCameraIdx", "0"));
        cameraList = new ArrayList<>();
        try {
            for (String id : cameraManager.getCameraIdList()) {
                CameraCharacteristics chars = cameraManager.getCameraCharacteristics(id);
                Integer facing = chars.get(CameraCharacteristics.LENS_FACING);
                String facingName = "External";
                if (facing != null) {
                    if (facing == CameraCharacteristics.LENS_FACING_FRONT) facingName = "Front";
                    else if (facing == CameraCharacteristics.LENS_FACING_BACK) facingName = "Back";
                }
                int idxNum = 1;
                try {
                    idxNum = Integer.parseInt(id) + 1;
                } catch (NumberFormatException ignored) {
                }
                cameraList.add(new CameraInfo(id, "-1", "#" + idxNum + " [" + facingName + "]"));
            }
        } catch (Exception e) {
            Log.e(TAG, "enumerateCameras failed", e);
        }
        cameraList.add(new CameraInfo("-1", "-1", "No camera"));

        if (currentCameraIndex < 0 || currentCameraIndex >= cameraList.size()) {
            currentCameraIndex = 0;
        }

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cameraList.size(); i++) {
            if (i > 0) sb.append("/");
            sb.append(cameraList.get(i).toString());
        }
        prefs.edit().putString("cameraList", sb.toString()).apply();
        openCamera();
    }

    // --- Service Lifecycle ---

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            firebaseAnalytics = FirebaseAnalytics.getInstance(this);
        } catch (Exception ignored) {
        }
        cameraManager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        nsdManager = (NsdManager) getSystemService(Context.NSD_SERVICE);
        cameraOpenCloseLock = new Semaphore(1);

        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
        long id0;
        long id1;
        if (prefs.contains("pref_id0")) {
            id0 = prefs.getLong("pref_id0", 0L);
            id1 = prefs.getLong("pref_id1", 0L);
        } else {
            UUID uuid = UUID.randomUUID();
            id0 = uuid.getLeastSignificantBits();
            id1 = uuid.getMostSignificantBits();
            prefs.edit().putLong("pref_id0", id0).putLong("pref_id1", id1).apply();
        }

        String model = Build.MODEL;
        String brand = Build.BRAND;
        if (!model.contains(brand)) {
            model = brand + " " + model;
        }
        String displayName = model.substring(0, 1).toUpperCase() + model.substring(1);
        nativeInitialize(id0, id1, displayName, MainActivity.APP_VERSION);

        if (supportedFormats == null) {
            supportedFormats = new ArrayList<>();
            supportedFormats.add(new VideoFormatSpec(640, 480, 30));
            List<VideoFormatSpec> candidates = Arrays.asList(
                    new VideoFormatSpec(3840, 2160, 30), new VideoFormatSpec(3840, 2160, 60),
                    new VideoFormatSpec(1080, 1920, 30), new VideoFormatSpec(1080, 1920, 60),
                    new VideoFormatSpec(720, 1280, 30), new VideoFormatSpec(720, 1280, 60),
                    new VideoFormatSpec(2560, 1440, 30), new VideoFormatSpec(2560, 1440, 60),
                    new VideoFormatSpec(1920, 1080, 30), new VideoFormatSpec(1920, 1080, 60),
                    new VideoFormatSpec(1280, 960, 30), new VideoFormatSpec(1280, 960, 60),
                    new VideoFormatSpec(1280, 720, 30), new VideoFormatSpec(1280, 720, 60),
                    new VideoFormatSpec(960, 540, 30), new VideoFormatSpec(960, 540, 60),
                    new VideoFormatSpec(640, 480, 60),
                    new VideoFormatSpec(640, 360, 30), new VideoFormatSpec(640, 360, 60)
            );
            try {
                MediaCodec probe = MediaCodec.createEncoderByType("video/avc");
                MediaCodecInfo.VideoCapabilities vc = probe.getCodecInfo()
                        .getCapabilitiesForType("video/avc").getVideoCapabilities();
                for (VideoFormatSpec spec : candidates) {
                    if (vc != null && vc.areSizeAndRateSupported(spec.width, spec.height, spec.fps)) {
                        supportedFormats.add(spec);
                    }
                }
                probe.release();
            } catch (Exception ignored) {
            }
        }

        serviceRunning = true;

        String serviceName = String.format("%016X", Long.reverseBytes(id0))
                + String.format("%016X", Long.reverseBytes(id1));
        NsdServiceInfo serviceInfo = new NsdServiceInfo();
        serviceInfo.setServiceName(serviceName);
        serviceInfo.setServiceType("_iriunwebcam._tcp.");
        serviceInfo.setPort(4699);
        nsdRegistrationListener = new NsdManager.RegistrationListener() {
            @Override public void onRegistrationFailed(NsdServiceInfo info, int err) {}
            @Override public void onUnregistrationFailed(NsdServiceInfo info, int err) {}
            @Override public void onServiceRegistered(NsdServiceInfo info) {}
            @Override public void onServiceUnregistered(NsdServiceInfo info) {}
        };
        if (nsdManager != null) {
            nsdManager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, nsdRegistrationListener);
        }

        isConnected = false;
        cameraThread = new HandlerThread("HT");
        cameraThread.start();
        cameraHandler = new Handler(cameraThread.getLooper());

        serviceThread = new HandlerThread("ST");
        serviceThread.start();
        serviceHandler = new Handler(serviceThread.getLooper());

        mainHandler.postDelayed(telemetryRunnable, 1000L);

        try {
            watermarkBitmap = BitmapFactory.decodeResource(getResources(), R.drawable.watermark);
            Drawable offDrawable = ContextCompat.getDrawable(this, R.drawable.ic_camera_off);
            cameraOffBitmap = Bitmap.createBitmap(640, 640, Bitmap.Config.ARGB_8888);
            if (offDrawable != null) {
                Canvas canvas = new Canvas(cameraOffBitmap);
                offDrawable.setBounds(0, 0, 640, 640);
                offDrawable.draw(canvas);
            }

            firstConnectionLogged = prefs.getBoolean("first_connection", false);
            if (!prefs.getBoolean("first_waiting", false)) {
                logEvent("first_waiting", null);
                prefs.edit().putBoolean("first_waiting", true).apply();
            }

            NetworkRequest req = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .build();
            connectivityManager = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (connectivityManager != null) {
                connectivityManager.registerNetworkCallback(req, networkCallback);
            }
        } catch (Exception e) {
            Toast.makeText(this, "Out of Memory error", Toast.LENGTH_LONG).show();
            stopSelf();
            sendBroadcast(new Intent(ACTION_CLOSE));
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            stopSelf();
            sendBroadcast(new Intent(ACTION_CLOSE));
            return START_STICKY;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    "com.iriun.webcam", "Iriun Webcam", NotificationManager.IMPORTANCE_NONE);
            channel.setLightColor(0xFF0000FF);
            channel.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.createNotificationChannel(channel);
            }
            PendingIntent pi = PendingIntent.getActivity(
                    this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
            Notification notification = new NotificationCompat.Builder(this, "com.iriun.webcam")
                    .setSmallIcon(R.drawable.ic_notification_logo)
                    .setContentTitle("App is running in background")
                    .setContentIntent(pi)
                    .setCategory(NotificationCompat.CATEGORY_SERVICE)
                    .setOngoing(true)
                    .build();
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    startForeground(2, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA);
                } else {
                    startForeground(2, notification);
                }
            } catch (Exception ignored) {
            }
        }

        isUnbound = false;
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
        if (serviceHandler != null) {
            serviceHandler.post(() -> enumerateCameras(prefs));
        }

        btAudioDeviceId = 0;
        if (audioManager != null) {
            for (AudioDeviceInfo dev : audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
                if (btAudioDeviceId == 0
                        && dev.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                        && MainActivity.isProVersion) {
                    btAudioDeviceId = dev.getId();
                    audioManager.startBluetoothSco();
                    mainHandler.postDelayed(() -> {
                        if (micState == 2 && activity != null) {
                            activity.showToast(Toast.LENGTH_SHORT, dev.getProductName() + " used for audio recording");
                        }
                    }, 3000L);
                }
            }
        }

        if (micState == 2) {
            nativeSetMic(btAudioDeviceId);
        }
        nativeSetPasscode(MainActivity.isProVersion ? prefs.getString("prefPasscode", "") : "");
        nativeSetGain(prefs.getInt("prefGain", 0));

        if (!nativeStarted) {
            nativeStart(this);
            nativeStarted = true;
        }

        if (batteryReceiver == null) {
            batteryReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent i) {
                    int level = i.getIntExtra("level", -1);
                    int scale = i.getIntExtra("scale", -1);
                    if (level >= 0 && scale > 0) {
                        int pct = (level * 100) / scale;
                        if (pct != batteryLevel) {
                            batteryLevel = pct;
                            notifyBatteryLevel();
                        }
                    }
                }
            };
            registerReceiver(batteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        }

        return START_STICKY;
    }

    @Override
    public void onRebind(Intent intent) {
        isUnbound = false;
        if (serviceHandler != null) {
            serviceHandler.post(this::publishSupportedSizes);
            serviceHandler.post(this::syncProButtonStates);
        }
    }

    @Override
    public boolean onUnbind(Intent intent) {
        isUnbound = true;
        if (MainActivity.isProVersion) {
            nativeCamButton(5, Build.VERSION.SDK_INT >= 30 ? 0 : 1);
        }
        if (serviceRunning && isConnected) {
            return true;
        }
        if (batteryReceiver != null) {
            unregisterReceiver(batteryReceiver);
            batteryReceiver = null;
        }
        nativeSetMic(-1);
        nativeStop();
        if (audioManager != null) {
            audioManager.stopBluetoothSco();
        }
        nativeStarted = false;
        if (serviceHandler != null) {
            serviceHandler.post(this::closeCamera);
        }
        return true;
    }

    @Override
    public void onDestroy() {
        serviceRunning = false;
        if (connectivityManager != null) {
            connectivityManager.unregisterNetworkCallback(networkCallback);
            connectivityManager = null;
        }
        if (audioManager != null) {
            audioManager.stopBluetoothSco();
        }
        if (batteryReceiver != null) {
            unregisterReceiver(batteryReceiver);
            batteryReceiver = null;
        }
        if (nsdRegistrationListener != null && nsdManager != null) {
            try {
                nsdManager.unregisterService(nsdRegistrationListener);
            } catch (Exception ignored) {
            }
            nsdRegistrationListener = null;
        }
        mainHandler.removeCallbacksAndMessages(null);
        if (serviceHandler != null) {
            serviceHandler.post(this::closeCamera);
        }
        nativeSetMic(-1);
        nativeStop();
        nativeStarted = false;

        if (serviceThread != null) {
            serviceThread.quitSafely();
            try {
                serviceThread.join();
            } catch (InterruptedException ignored) {
            }
            serviceThread = null;
            serviceHandler = null;
        }
        if (cameraThread != null) {
            cameraThread.quitSafely();
            try {
                cameraThread.join();
            } catch (InterruptedException ignored) {
            }
            cameraThread = null;
            cameraHandler = null;
        }
        nativeDestroy();
        watermarkBitmap = null;
        cameraOffBitmap = null;
        textureView = null;
        super.onDestroy();
    }

    private final class RenderThread extends Thread {
        private final boolean cameraDisabled;

        RenderThread(boolean cameraDisabled) {
            this.cameraDisabled = cameraDisabled;
        }

        @Override
        public void run() {
            cameraOpenCloseLock.release();
            if (eglInputSurface == null) return;
            eglInputSurface.makeCurrent();

            TextureRender renderer;
            if (cameraDisabled) {
                renderer = new TextureRender(captureSize, watermarkBitmap, cameraOffBitmap);
                if (getStreamState() == 1) {
                    setStreamState(2);
                    if (serviceHandler != null) {
                        serviceHandler.post(() -> {
                            if (activity != null) {
                                activity.runOnUiThread(() -> {
                                    activity.showCameraPreview(false);
                                    activity.setCameraSwitchEnabled(true);
                                });
                            }
                        });
                    }
                }
            } else {
                renderer = new TextureRender(captureSize, watermarkBitmap, null);
                if (!createCaptureSession(renderer.surfaceTexture)) {
                    releaseEncodingResources();
                    renderer.release();
                    return;
                }
                for (int i = 0; i < 100 && getStreamState() == 1; i++) {
                    sleepQuietly(50);
                }
                if (getStreamState() == 3) {
                    setStreamState(2);
                    if (serviceHandler != null) {
                        serviceHandler.post(() -> {
                            if (activity != null) {
                                activity.runOnUiThread(() -> {
                                    activity.setTorchButtonVisible(flashAvailable);
                                    activity.setCameraSwitchEnabled(true);
                                });
                            }
                        });
                    }
                    updateRepeatingRequest();
                }
            }

            try {
                mediaCodec.start();
                updateSensorRotation();
                renderer.updateTransform(encodeSize, sensorTransformRotation, isFlipped);
                syncProButtonStates();
                long watermarkStartMs = SystemClock.elapsedRealtime();

                while (getStreamState() == 2) {
                    if (!isConnected) {
                        sleepQuietly(100);
                        continue;
                    }
                    if (cameraDisabled) {
                        for (int k = 0; k < 5 && getStreamState() == 2; k++) {
                            sleepQuietly(100);
                        }
                        if (nativeWaitForVideoAck()) {
                            sleepQuietly(10);
                            continue;
                        }
                    } else {
                        if (nativeWaitForVideoAck()) {
                            sleepQuietly(10);
                            continue;
                        }
                        if (!renderer.awaitNewImage()) {
                            continue;
                        }
                    }

                    waitingForFirstFrame = false;
                    long elapsed = SystemClock.elapsedRealtime() - watermarkStartMs;
                    float alpha;
                    if (elapsed < 0 || (MainActivity.isProVersion && !MainActivity.isTrialVersion)) {
                        alpha = 0.0f;
                    } else if (elapsed < 3000) {
                        alpha = elapsed / 3000.0f;
                    } else if (elapsed < 14000) {
                        alpha = 1.0f;
                    } else if (elapsed < 17000) {
                        alpha = 1.0f - ((elapsed - 14000) / 3000.0f);
                    } else {
                        watermarkStartMs = SystemClock.elapsedRealtime() + 180000L;
                        alpha = 0.0f;
                    }

                    renderer.updateTransform(encodeSize, sensorTransformRotation, isFlipped);
                    renderer.drawFrame(encodeSize, alpha);
                    eglInputSurface.setPresentationTime((long) (nativeGetTimeStamp() * 1.0E9));
                    eglInputSurface.swapBuffers();
                }
            } catch (Exception e) {
                Log.e(TAG, "RenderThread error", e);
            } finally {
                releaseEncodingResources();
                renderer.release();
            }
        }
    }
}
