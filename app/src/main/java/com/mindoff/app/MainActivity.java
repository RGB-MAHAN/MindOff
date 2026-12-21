package com.mindoff.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.net.Uri;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Calendar;
import java.util.Iterator;
import java.util.concurrent.Executor;

public class MainActivity extends Activity {
    private static final int REQ_EXPORT = 9101;
    private static final int REQ_IMPORT = 9102;
    private static final int REQ_NOTIFY = 9103;
    private static final String PREFS = "mindoff_secure";
    private static final String CHANNEL_ID = "mindoff_reminders";

    private WebView webView;
    private MindDb db;
    private ValueCallback<Uri[]> fileCallback;
    private String pendingExportJson;
    private final Executor mainExecutor = Runnable::run;
    private static final String AI_KEY_ALIAS = "mindoff_ai_key";
    private static final String AI_PREF = "mindoff_ai_secure";

    private static SecretKey getAiSecretKey() throws Exception {
        java.security.KeyStore ks = java.security.KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(AI_KEY_ALIAS)) return ((SecretKey) ks.getKey(AI_KEY_ALIAS, null));
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(AI_KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return kg.generateKey();
    }
    private static String encryptAi(String plain) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, getAiSecretKey());
        byte[] iv=c.getIV(), data=c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        byte[] all=new byte[iv.length+data.length]; System.arraycopy(iv,0,all,0,iv.length); System.arraycopy(data,0,all,iv.length,data.length);
        return Base64.getEncoder().encodeToString(all);
    }
    private static String decryptAi(String enc) throws Exception {
        byte[] all=Base64.getDecoder().decode(enc); byte[] iv=new byte[12]; byte[] data=new byte[all.length-12];
        System.arraycopy(all,0,iv,0,12); System.arraycopy(all,12,data,0,data.length); Cipher c=Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE,getAiSecretKey(),new GCMParameterSpec(128,iv)); return new String(c.doFinal(data),StandardCharsets.UTF_8);
    }
    private String aiToken(String provider){try{return decryptAi(getPreferences(0).getString("ai_token_"+provider,""));}catch(Exception e){return "";}}
    private void postAiResult(boolean ok,String text){runOnUiThread(()->{if(webView!=null)webView.evaluateJavascript("window.aiNativeResult && window.aiNativeResult("+JSONObject.quote(ok?"true":"false")+","+JSONObject.quote(text==null?"":text)+")",null);});}

    private static String hash(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] out = md.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (byte x : out) b.append(String.format("%02x", x));
            return b.toString();
        } catch (Exception e) { return value; }
    }

    public static class MindDb extends SQLiteOpenHelper {
        MindDb(Context c) { super(c, "mindoff.db", null, 2); }
        @Override public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE state (id INTEGER PRIMARY KEY, json TEXT NOT NULL)");
            db.execSQL("INSERT INTO state(id,json) VALUES(1,'')");
            createTables(db);
        }
        private static void createTables(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS tasks (id TEXT PRIMARY KEY, json TEXT NOT NULL)");
            db.execSQL("CREATE TABLE IF NOT EXISTS notes (id TEXT PRIMARY KEY, json TEXT NOT NULL)");
            db.execSQL("CREATE TABLE IF NOT EXISTS thoughts (id TEXT PRIMARY KEY, json TEXT NOT NULL)");
            db.execSQL("CREATE TABLE IF NOT EXISTS habits (id TEXT PRIMARY KEY, json TEXT NOT NULL)");
            db.execSQL("CREATE TABLE IF NOT EXISTS urge_logs (id TEXT PRIMARY KEY, json TEXT NOT NULL)");
            db.execSQL("CREATE TABLE IF NOT EXISTS sleep_logs (id TEXT PRIMARY KEY, json TEXT NOT NULL)");
            db.execSQL("CREATE TABLE IF NOT EXISTS focus_sessions (id TEXT PRIMARY KEY, json TEXT NOT NULL)");
            db.execSQL("CREATE TABLE IF NOT EXISTS daily_reviews (id TEXT PRIMARY KEY, json TEXT NOT NULL)");
            db.execSQL("CREATE TABLE IF NOT EXISTS weekly_reviews (id TEXT PRIMARY KEY, json TEXT NOT NULL)");
            db.execSQL("CREATE TABLE IF NOT EXISTS settings (id INTEGER PRIMARY KEY, json TEXT NOT NULL)");
            db.execSQL("CREATE TABLE IF NOT EXISTS progress (id INTEGER PRIMARY KEY, json TEXT NOT NULL)");
        }
        @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) { createTables(db); }
        synchronized String read() {
            try (android.database.Cursor c = getReadableDatabase().rawQuery("SELECT json FROM state WHERE id=1", null)) {
                return c.moveToFirst() ? c.getString(0) : "";
            }
        }
        synchronized void write(String json) {
            SQLiteDatabase d = getWritableDatabase();
            d.beginTransaction();
            try {
                d.execSQL("UPDATE state SET json=? WHERE id=1", new Object[]{json});
                JSONObject root = new JSONObject(json);
                syncArray(d, "tasks", root.optJSONArray("tasks"));
                syncArray(d, "notes", root.optJSONArray("notes"));
                syncArray(d, "thoughts", root.optJSONArray("thoughts"));
                syncArray(d, "habits", root.optJSONArray("habits"));
                syncArray(d, "urge_logs", root.optJSONArray("urgeLogs"));
                syncArray(d, "sleep_logs", root.optJSONArray("sleepLogs"));
                syncArray(d, "focus_sessions", root.optJSONArray("focusSessions"));
                syncArray(d, "daily_reviews", root.optJSONArray("dailyReviews"));
                syncArray(d, "weekly_reviews", root.optJSONArray("weeklyReviews"));
                JSONObject settings = root.optJSONObject("settings");
                if (settings != null) d.execSQL("INSERT OR REPLACE INTO settings(id,json) VALUES(1,?)", new Object[]{settings.toString()});
                JSONObject progress = new JSONObject();
                progress.put("rewards", root.optJSONObject("rewards"));
                progress.put("planStart", settings == null ? JSONObject.NULL : settings.optString("planStart", ""));
                d.execSQL("INSERT OR REPLACE INTO progress(id,json) VALUES(1,?)", new Object[]{progress.toString()});
                d.setTransactionSuccessful();
            } catch (Exception ignored) { }
            finally { d.endTransaction(); }
        }
        private void syncArray(SQLiteDatabase db, String table, JSONArray a) throws JSONException {
            db.delete(table, null, null);
            if (a == null) return;
            for (int i=0;i<a.length();i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id", String.valueOf(i));
                db.execSQL("INSERT OR REPLACE INTO "+table+"(id,json) VALUES(?,?)", new Object[]{id,o.toString()});
            }
        }
        synchronized void clearAll() { getWritableDatabase().execSQL("UPDATE state SET json='' WHERE id=1"); }
    }

    public class Bridge {
        @JavascriptInterface public String loadState() { return db.read(); }
        @JavascriptInterface public void saveState(String json) { db.write(json); }
        @JavascriptInterface public void clearState() { db.clearAll(); }
        @JavascriptInterface public void finishActivity() { runOnUiThread(MainActivity.this::finish); }
        @JavascriptInterface public void toast(String message) { runOnUiThread(() -> Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show()); }

        @JavascriptInterface public boolean isLockEnabled() { return getPreferences(0).getBoolean("lock_enabled", false); }
        @JavascriptInterface public void setLockEnabled(boolean enabled) {
            getPreferences(0).edit().putBoolean("lock_enabled", enabled).apply();
        }
        @JavascriptInterface public boolean hasPin() { return getPreferences(0).contains("pin_hash"); }
        @JavascriptInterface public boolean setPin(String pin) {
            if (pin == null || pin.length() < 4) return false;
            getPreferences(0).edit().putString("pin_hash", hash(pin)).apply();
            return true;
        }
        @JavascriptInterface public boolean verifyPin(String pin) {
            String h = getPreferences(0).getString("pin_hash", "");
            return !h.isEmpty() && h.equals(hash(pin == null ? "" : pin));
        }
        @JavascriptInterface public void clearPin() { getPreferences(0).edit().remove("pin_hash").apply(); }
        @JavascriptInterface public boolean canUseBiometric() {
            return Build.VERSION.SDK_INT >= 28;
        }
        @JavascriptInterface public void biometricUnlock() {
            if (Build.VERSION.SDK_INT < 28) return;
            if (Build.VERSION.SDK_INT >= 30) {
                android.hardware.biometrics.BiometricPrompt prompt = new android.hardware.biometrics.BiometricPrompt.Builder(MainActivity.this)
                        .setTitle("باز کردن MindOff").setSubtitle("از قفل خود گوشی یا بیومتریک استفاده کن")
                        .setDescription("اطلاعات خصوصی MindOff محافظت شده‌اند.")
                        .setAllowedAuthenticators(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG | android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL).build();
                android.os.CancellationSignal signal = new android.os.CancellationSignal();
                prompt.authenticate(signal, mainExecutor, new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback(){
                    @Override public void onAuthenticationSucceeded(android.hardware.biometrics.BiometricPrompt.AuthenticationResult result){runOnUiThread(()->webView.evaluateJavascript("window.nativeUnlock && window.nativeUnlock()",null));}
                    @Override public void onAuthenticationError(int code,CharSequence msg){runOnUiThread(()->webView.evaluateJavascript("window.nativeBiometricFailed && window.nativeBiometricFailed()",null));}
                });
            } else {
                android.hardware.biometrics.BiometricPrompt prompt = new android.hardware.biometrics.BiometricPrompt.Builder(MainActivity.this).setTitle("باز کردن MindOff").setSubtitle("تأیید هویت").setDescription("اطلاعات خصوصی MindOff محافظت شده‌اند.").setNegativeButton("استفاده از PIN برنامه",mainExecutor,(d,w)->{}).build();
                android.os.CancellationSignal signal=new android.os.CancellationSignal(); prompt.authenticate(signal,mainExecutor,new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback(){@Override public void onAuthenticationSucceeded(android.hardware.biometrics.BiometricPrompt.AuthenticationResult result){runOnUiThread(()->webView.evaluateJavascript("window.nativeUnlock && window.nativeUnlock()",null));}@Override public void onAuthenticationError(int code,CharSequence msg){runOnUiThread(()->webView.evaluateJavascript("window.nativeBiometricFailed && window.nativeBiometricFailed()",null));}});
            }
        }

        @JavascriptInterface public void setLockDelay(long ms) { getPreferences(0).edit().putLong("lock_delay_ms", ms).apply(); }
        @JavascriptInterface public long getLockDelay() { return getPreferences(0).getLong("lock_delay_ms", 0L); }
        @JavascriptInterface public void setAiConfig(String provider, String model, String token) {
            try { String p=provider==null?"openai":provider; String m=model==null?"":model; getPreferences(0).edit().putString("ai_provider",p).putString("ai_model",m).putString("ai_token_"+p,encryptAi(token==null?"":token)).apply(); }
            catch(Exception ignored){}
        }
        @JavascriptInterface public String getAiConfig() {
            JSONObject o=new JSONObject(); try{o.put("provider",getPreferences(0).getString("ai_provider","openai"));o.put("model",getPreferences(0).getString("ai_model",""));o.put("hasToken",!aiToken(getPreferences(0).getString("ai_provider","openai")).isEmpty());}catch(Exception ignored){} return o.toString();
        }
        @JavascriptInterface public void clearAiConfig(){getPreferences(0).edit().remove("ai_provider").remove("ai_model").remove("ai_token_openai").remove("ai_token_gemini").remove("ai_token_anthropic").remove("ai_token_groq").remove("ai_token_openrouter").apply();}
        @JavascriptInterface public void openUrl(String url){try{Intent i=new Intent(Intent.ACTION_VIEW,Uri.parse(url));startActivity(i);}catch(Exception ignored){}}
        @JavascriptInterface public void startAiChat(String provider,String message,String systemPrompt,String contextJson){
            final String p=provider==null?"openai":provider; final String token=aiToken(p); final String model=getPreferences(0).getString("ai_model","");
            if(token.isEmpty()){postAiResult(false,"اول یک توکن API اضافه کن.");return;}
            new Thread(()->{try{String prompt=(systemPrompt==null?"":systemPrompt)+"\n\nAPP CONTEXT (JSON):\n"+(contextJson==null?"{}":contextJson)+"\n\nUSER REQUEST:\n"+(message==null?"":message);String out=callAi(p,model,token,prompt);postAiResult(true,out);}catch(Exception e){postAiResult(false,"ارتباط با سرویس AI ناموفق بود: "+e.getMessage());}}).start();
        }
        private String callAi(String provider,String model,String token,String prompt) throws Exception {
            String p=provider.toLowerCase(); HttpURLConnection c;
            if("gemini".equals(p)){String m=model==null||model.isEmpty()?"gemini-3.6-flash":model;URL u=new URL("https://generativelanguage.googleapis.com/v1beta/models/"+m+":generateContent");c=(HttpURLConnection)u.openConnection();c.setRequestMethod("POST");c.setRequestProperty("Content-Type","application/json");c.setRequestProperty("x-goog-api-key",token);c.setDoOutput(true);JSONObject body=new JSONObject().put("contents",new JSONArray().put(new JSONObject().put("parts",new JSONArray().put(new JSONObject().put("text",prompt)))));return readAi(c,body.toString(),"gemini");}
            String base="https://api.openai.com/v1/chat/completions";if("groq".equals(p))base="https://api.groq.com/openai/v1/chat/completions";if("openrouter".equals(p))base="https://openrouter.ai/api/v1/chat/completions";if("anthropic".equals(p))base="https://api.anthropic.com/v1/messages";
            URL u=new URL(base);c=(HttpURLConnection)u.openConnection();c.setRequestMethod("POST");c.setRequestProperty("Content-Type","application/json");c.setDoOutput(true);
            if("anthropic".equals(p)){c.setRequestProperty("x-api-key",token);c.setRequestProperty("anthropic-version","2023-06-01");JSONObject b=new JSONObject().put("model",model==null||model.isEmpty()?"claude-sonnet-4-5":model).put("max_tokens",1800).put("system","You are MindOff Assistant. Never diagnose or claim treatment.").put("messages",new JSONArray().put(new JSONObject().put("role","user").put("content",prompt)));return readAi(c,b.toString(),"anthropic");}
            c.setRequestProperty("Authorization","Bearer "+token);if("openrouter".equals(p)){c.setRequestProperty("HTTP-Referer","https://mindoff.app");c.setRequestProperty("X-Title","MindOff");}
            JSONObject b=new JSONObject().put("model",model==null||model.isEmpty()?"gpt-5-mini":model).put("messages",new JSONArray().put(new JSONObject().put("role","system").put("content","You are MindOff Assistant. Never diagnose or claim treatment.")).put(new JSONObject().put("role","user").put("content",prompt))).put("temperature",0.4);return readAi(c,b.toString(),"openai");
        }
        private String readAi(HttpURLConnection c,String body,String kind) throws Exception {try(OutputStream os=c.getOutputStream()){os.write(body.getBytes(StandardCharsets.UTF_8));}int code=c.getResponseCode();InputStream is=code>=200&&code<300?c.getInputStream():c.getErrorStream();BufferedReader r=new BufferedReader(new InputStreamReader(is,StandardCharsets.UTF_8));StringBuilder sb=new StringBuilder();String line;while((line=r.readLine())!=null)sb.append(line);if(code<200||code>=300)throw new Exception("HTTP "+code+": "+sb);JSONObject j=new JSONObject(sb.toString());if("gemini".equals(kind)){return j.optJSONArray("candidates").optJSONObject(0).optJSONObject("content").optJSONArray("parts").optJSONObject(0).optString("text","");}if("anthropic".equals(kind)){return j.optJSONArray("content").optJSONObject(0).optString("text","");}return j.optJSONArray("choices").optJSONObject(0).optJSONObject("message").optString("content","");}

        @JavascriptInterface public void requestNotificationPermission() {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY);
        }
        @JavascriptInterface public void scheduleDaily(String id, String title, String body, int hour, int minute, boolean enabled) {
            ReminderReceiver.schedule(MainActivity.this, id, title, body, hour, minute, enabled);
        }
        @JavascriptInterface public void scheduleWeekly(String id, String title, String body, int hour, int minute, String daysCsv, boolean enabled) {
            ReminderReceiver.scheduleWeekly(MainActivity.this, id, title, body, hour, minute, daysCsv, enabled);
        }
        @JavascriptInterface public void cancelReminder(String id) { ReminderReceiver.schedule(MainActivity.this, id, "", "", 0, 0, false); }

        @JavascriptInterface public void exportJson(String json, String filename) {
            pendingExportJson = json;
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("application/json");
            i.putExtra(Intent.EXTRA_TITLE, filename == null ? "MindOff-backup.json" : filename);
            startActivityForResult(i, REQ_EXPORT);
        }
        @JavascriptInterface public void importJson() {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("application/json");
            startActivityForResult(i, REQ_IMPORT);
        }
        @JavascriptInterface public void openAppNotificationSettings() {
            Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            startActivity(i);
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        db = new MindDb(this);
        webView = new WebView(this);
        setContentView(webView);
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true); s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true); s.setAllowContentAccess(true); s.setBuiltInZoomControls(false); s.setDisplayZoomControls(false);
        s.setMediaPlaybackRequiresUserGesture(true);
        webView.addJavascriptInterface(new Bridge(), "Android");
        webView.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                view.evaluateJavascript("window.nativeLockCheck && window.nativeLockCheck()", null);
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = cb;
                try { startActivityForResult(params.createIntent(), 9001); return true; }
                catch (Exception e) { fileCallback = null; return false; }
            }
        });
        webView.loadUrl("file:///android_asset/app.html");
        getPreferences(0).edit().remove("background_at").apply();
    }

    @Override protected void onPause() {
        super.onPause();
        getPreferences(0).edit().putLong("background_at", System.currentTimeMillis()).apply();
    }

    @Override protected void onResume() {
        super.onResume();
        long at=getPreferences(0).getLong("background_at",0L), delay=getPreferences(0).getLong("lock_delay_ms",0L);
        if(at>0 && getPreferences(0).getBoolean("lock_enabled",false) && (delay<=0 || System.currentTimeMillis()-at>=delay))
            runOnUiThread(()->{if(webView!=null)webView.evaluateJavascript("window.nativeLockCheck && window.nativeLockCheck()",null);});
        getPreferences(0).edit().remove("background_at").apply();
    }

    @Override public void onBackPressed() {
        webView.evaluateJavascript("(window.goBackInApp ? window.goBackInApp() : false)", result -> {
            if ("false".equals(result)) webView.evaluateJavascript("window.confirmExit && window.confirmExit()", null);
        });
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 9001) {
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    int n = data.getClipData().getItemCount(); results = new Uri[n];
                    for (int i=0;i<n;i++) results[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data.getData() != null) results = new Uri[]{data.getData()};
            }
            if (fileCallback != null) fileCallback.onReceiveValue(results); fileCallback = null;
        } else if (requestCode == REQ_EXPORT && resultCode == RESULT_OK && data != null && pendingExportJson != null) {
            try (OutputStream out = getContentResolver().openOutputStream(data.getData())) {
                if (out != null) out.write(pendingExportJson.getBytes(StandardCharsets.UTF_8));
                webView.evaluateJavascript("window.nativeExportDone && window.nativeExportDone(true)", null);
            } catch (Exception e) { webView.evaluateJavascript("window.nativeExportDone && window.nativeExportDone(false)", null); }
            pendingExportJson = null;
        } else if (requestCode == REQ_IMPORT && resultCode == RESULT_OK && data != null && data.getData() != null) {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(getContentResolver().openInputStream(data.getData()), StandardCharsets.UTF_8))) {
                StringBuilder b = new StringBuilder(); String line; while((line=r.readLine())!=null) b.append(line).append('\n');
                String js = JSONObject.quote(b.toString());
                webView.evaluateJavascript("window.nativeImport && window.nativeImport("+js+")", null);
            } catch (Exception e) { webView.evaluateJavascript("window.nativeImportError && window.nativeImportError()", null); }
        }
    }

    @Override protected void onDestroy() {
        if (webView != null) { webView.removeJavascriptInterface("Android"); webView.destroy(); }
        if (db != null) db.close();
        super.onDestroy();
    }
}
