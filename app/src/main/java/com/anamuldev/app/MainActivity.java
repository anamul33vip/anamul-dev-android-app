package com.anamuldev.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.SystemClock;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.SslErrorHandler;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.net.http.SslError;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public class MainActivity extends Activity {
    private static final int FILE_PICKER_REQUEST = 1042;
    private static final long RELOCK_AFTER_BACKGROUND_MS = 60_000L;
    private static final String START_URL = "https://devyasin2-zbsop9c5.manus.space/";
    private static final String SITE_HOST = "devyasin2-zbsop9c5.manus.space";

    private WebView webView;
    private ProgressBar progressBar;
    private FrameLayout webRoot;
    private AlertDialog lockDialog;
    private ValueCallback<Uri[]> uploadCallback;
    private Bundle pendingSavedState;
    private boolean passcodeEnabled;
    private boolean appUnlocked;
    private boolean webCreated;
    private long backgroundAt;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.rgb(8, 8, 8));
        getWindow().setNavigationBarColor(Color.rgb(8, 8, 8));
        pendingSavedState = savedInstanceState;
        passcodeEnabled = getResources().getBoolean(R.bool.custom_passcode_enabled);
        if (passcodeEnabled) {
            showPasscodeGate();
        } else {
            unlockAndShowApp();
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (passcodeEnabled && webCreated && appUnlocked && backgroundAt > 0 &&
                SystemClock.elapsedRealtime() - backgroundAt >= RELOCK_AFTER_BACKGROUND_MS) {
            backgroundAt = 0;
            appUnlocked = false;
            showPasscodeGate();
        }
    }

    @Override
    protected void onStop() {
        if (passcodeEnabled && appUnlocked && !isFinishing()) {
            backgroundAt = SystemClock.elapsedRealtime();
        }
        super.onStop();
    }

    private void showPasscodeGate() {
        if (lockDialog != null && lockDialog.isShowing()) return;
        if (webView != null) webView.onPause();

        FrameLayout gate = new FrameLayout(this);
        gate.setBackgroundColor(Color.rgb(8, 8, 8));
        TextView prompt = new TextView(this);
        prompt.setText("Enter the app passcode to continue");
        prompt.setTextColor(Color.WHITE);
        prompt.setTextSize(16);
        prompt.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams promptParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        promptParams.setMargins(dp(28), dp(28), dp(28), dp(28));
        gate.addView(prompt, promptParams);
        setContentView(gate);

        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setHint("App passcode");
        input.setTextColor(Color.BLACK);
        input.setHintTextColor(Color.GRAY);
        input.setPadding(dp(14), dp(12), dp(14), dp(12));

        LinearLayout field = new LinearLayout(this);
        field.setOrientation(LinearLayout.VERTICAL);
        TextView help = new TextView(this);
        help.setText("This lock is checked on this device. ANAMUL DEV does not receive the passcode.");
        help.setTextColor(Color.DKGRAY);
        help.setTextSize(13);
        help.setPadding(0, 0, 0, dp(12));
        field.addView(help);
        field.addView(input);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.custom_app_name))
                .setView(field)
                .setPositiveButton("Unlock", null)
                .setNegativeButton("Exit", (d, which) -> finish())
                .create();
        dialog.setCancelable(false);
        dialog.setCanceledOnTouchOutside(false);
        lockDialog = dialog;
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String passcode = input.getText().toString();
                if (passcode.length() < 4 || passcode.length() > 64) {
                    input.setError("Enter the passcode you chose when building this app.");
                    return;
                }
                View unlockButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                unlockButton.setEnabled(false);
                ((android.widget.Button) unlockButton).setText("Checking…");
                new Thread(() -> {
                    boolean matches = verifyPasscode(passcode);
                    runOnUiThread(() -> {
                        if (isFinishing() || lockDialog != dialog) return;
                        if (matches) {
                            lockDialog = null;
                            dialog.dismiss();
                            unlockAndShowApp();
                        } else {
                            input.setText("");
                            input.setError("Incorrect passcode. Try again.");
                            unlockButton.setEnabled(true);
                            ((android.widget.Button) unlockButton).setText("Unlock");
                        }
                    });
                }, "anamul-passcode-check").start();
            });
            input.requestFocus();
        });
        dialog.show();
    }

    private boolean verifyPasscode(String passcode) {
        byte[] salt = null;
        byte[] expected = null;
        byte[] actual = null;
        byte[] password = null;
        try {
            salt = fromHex(getString(R.string.custom_passcode_salt));
            expected = fromHex(getString(R.string.custom_passcode_hash));
            if (salt.length < 16 || expected.length != 32) return false;
            password = passcode.getBytes(StandardCharsets.UTF_8);
            int iterations = getResources().getInteger(R.integer.custom_pbkdf2_iterations);
            actual = pbkdf2Sha256(password, salt, iterations);
            return MessageDigest.isEqual(expected, actual);
        } catch (Exception ignored) {
            return false;
        } finally {
            if (salt != null) Arrays.fill(salt, (byte) 0);
            if (expected != null) Arrays.fill(expected, (byte) 0);
            if (actual != null) Arrays.fill(actual, (byte) 0);
            if (password != null) Arrays.fill(password, (byte) 0);
        }
    }

    private static byte[] pbkdf2Sha256(byte[] password, byte[] salt, int iterations) throws Exception {
        if (iterations < 100_000 || iterations > 500_000) throw new IllegalArgumentException("Invalid PBKDF2 iteration count");
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(password, "HmacSHA256"));
        byte[] block = Arrays.copyOf(salt, salt.length + 4);
        block[block.length - 1] = 1;
        byte[] u = mac.doFinal(block);
        byte[] result = u.clone();
        for (int i = 1; i < iterations; i++) {
            u = mac.doFinal(u);
            for (int j = 0; j < result.length; j++) result[j] ^= u[j];
        }
        Arrays.fill(block, (byte) 0);
        Arrays.fill(u, (byte) 0);
        return result;
    }

    private static byte[] fromHex(String hex) {
        if (hex == null || (hex.length() & 1) != 0) throw new IllegalArgumentException("Invalid hex value");
        byte[] result = new byte[hex.length() / 2];
        for (int i = 0; i < result.length; i++) {
            int high = Character.digit(hex.charAt(i * 2), 16);
            int low = Character.digit(hex.charAt(i * 2 + 1), 16);
            if (high < 0 || low < 0) throw new IllegalArgumentException("Invalid hex value");
            result[i] = (byte) ((high << 4) | low);
        }
        return result;
    }

    private void unlockAndShowApp() {
        appUnlocked = true;
        backgroundAt = 0;
        if (lockDialog != null) {
            AlertDialog old = lockDialog;
            lockDialog = null;
            old.dismiss();
        }
        if (!webCreated) {
            initializeWebView();
        } else {
            setContentView(webRoot);
            webView.onResume();
        }
    }

    private void initializeWebView() {
        webRoot = new FrameLayout(this);
        webRoot.setBackgroundColor(Color.rgb(8, 8, 8));
        webView = new WebView(this);
        webView.setBackgroundColor(Color.rgb(8, 8, 8));
        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgressTintList(android.content.res.ColorStateList.valueOf(Color.rgb(45, 150, 255)));
        progressBar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Color.rgb(45, 150, 255)));
        webRoot.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams progressLayout = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3), Gravity.TOP);
        webRoot.addView(progressBar, progressLayout);
        setContentView(webRoot);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setSupportMultipleWindows(false);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return routeUrl(request.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return routeUrl(Uri.parse(url));
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                handler.cancel();
                Toast.makeText(MainActivity.this, "Secure connection failed", Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) {
                    Toast.makeText(MainActivity.this, "Could not load ANAMUL DEV. Check your internet and retry.", Toast.LENGTH_LONG).show();
                }
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int progress) {
                progressBar.setProgress(progress);
                progressBar.setVisibility(progress >= 100 ? View.GONE : View.VISIBLE);
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams fileChooserParams) {
                if (uploadCallback != null) uploadCallback.onReceiveValue(null);
                uploadCallback = callback;
                try {
                    Intent picker = fileChooserParams.createIntent();
                    startActivityForResult(picker, FILE_PICKER_REQUEST);
                    return true;
                } catch (ActivityNotFoundException exception) {
                    uploadCallback = null;
                    Toast.makeText(MainActivity.this, "No file picker is available on this device", Toast.LENGTH_LONG).show();
                    return false;
                }
            }
        });

        webView.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition,
                                        String mimeType, long contentLength) {
                try {
                    DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
                    request.setTitle(URLUtil.guessFileName(url, contentDisposition, mimeType));
                    request.setDescription("Downloading from ANAMUL DEV");
                    request.setMimeType(mimeType);
                    request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                    request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS,
                            URLUtil.guessFileName(url, contentDisposition, mimeType));
                    String cookie = CookieManager.getInstance().getCookie(url);
                    if (cookie != null) request.addRequestHeader("Cookie", cookie);
                    if (userAgent != null) request.addRequestHeader("User-Agent", userAgent);
                    DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
                    manager.enqueue(request);
                    Toast.makeText(MainActivity.this, "Download started", Toast.LENGTH_SHORT).show();
                } catch (Exception exception) {
                    Toast.makeText(MainActivity.this, "Could not start download", Toast.LENGTH_LONG).show();
                }
            }
        });

        webCreated = true;
        Bundle state = pendingSavedState;
        pendingSavedState = null;
        if (state == null || webView.restoreState(state) == null) {
            webView.loadUrl(START_URL);
        }
    }

    private boolean routeUrl(Uri uri) {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme();
        String host = uri.getHost() == null ? "" : uri.getHost();
        if ((scheme.equals("https") || scheme.equals("http")) &&
                (host.equals(SITE_HOST) || host.endsWith("." + SITE_HOST))) return false;
        if (scheme.equals("https") || scheme.equals("http") || scheme.equals("mailto")) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, uri));
            } catch (ActivityNotFoundException ignored) {
                Toast.makeText(this, "No app can open this link", Toast.LENGTH_SHORT).show();
            }
            return true;
        }
        return true;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == FILE_PICKER_REQUEST) {
            if (uploadCallback != null) {
                Uri[] results = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
                uploadCallback.onReceiveValue(results);
                uploadCallback = null;
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (webView != null) webView.saveState(outState);
    }

    @Override
    public void onBackPressed() {
        if (!appUnlocked) return;
        if (webView != null && webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (lockDialog != null) {
            lockDialog.dismiss();
            lockDialog = null;
        }
        if (webView != null) {
            webView.stopLoading();
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
