package br.rutracc.minhascontas;

import android.Manifest;
import androidx.credentials.Credential;
import androidx.credentials.CredentialManager;
import androidx.credentials.CredentialManagerCallback;
import androidx.credentials.CustomCredential;
import androidx.credentials.GetCredentialRequest;
import androidx.credentials.GetCredentialResponse;
import androidx.credentials.exceptions.GetCredentialException;
import com.google.android.libraries.identity.googleid.GetGoogleIdOption;
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential;
import java.util.concurrent.Executor;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.CancellationSignal;
import android.view.View;
import org.json.JSONObject;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

public class MainActivity extends Activity {
    private static final int ESCOLHER_ARQUIVO = 1;
    private WebView web;
    private ValueCallback<Uri[]> retornoArquivo;
    private long saiuEm = 0;
    private boolean pedindo = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        web = new WebView(this);
        web.setBackgroundColor(0xFF000000);
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);      // guarda as contas no celular
        s.setAllowFileAccess(true);
        s.setAllowUniversalAccessFromFileURLs(true); // permite falar com o Firebase (sincronização)
        s.setTextZoom(100);
        s.setSupportZoom(false);           // sem zoom
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView v, String url) { entregarLogin(); }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (retornoArquivo != null) retornoArquivo.onReceiveValue(null);
                retornoArquivo = cb;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                try {
                    startActivityForResult(Intent.createChooser(i, "Escolha o backup"), ESCOLHER_ARQUIVO);
                } catch (Exception e) {
                    retornoArquivo = null;
                    return false;
                }
                return true;
            }
        });
        web.addJavascriptInterface(new Ponte(), "Android");
        web.loadUrl("file:///android_asset/www/index.html");

        if (travaAtiva()) { web.setVisibility(View.INVISIBLE); pedirDigital(false); }
        tratarLink(getIntent());
    }

    // ---------- Login com Google dentro do app (Credential Manager) ----------
    private static final String WEB_CLIENT_ID = "353253958164-bm3njqcamn3jbi57gmbsubm8sbslijsp.apps.googleusercontent.com";

    private void jsGoogle(String funcao, String valor) {
        final String js = "window." + funcao + "&&window." + funcao + "(" + JSONObject.quote(valor) + ")";
        runOnUiThread(() -> web.evaluateJavascript(js, null));
    }

    private void iniciarGoogle() {
        try {
            GetGoogleIdOption opcao = new GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(false)
                .setServerClientId(WEB_CLIENT_ID)
                .build();
            GetCredentialRequest pedido = new GetCredentialRequest.Builder().addCredentialOption(opcao).build();
            CredentialManager cm = CredentialManager.create(this);
            Executor ex = new Executor() { public void execute(Runnable r) { runOnUiThread(r); } };
            cm.getCredentialAsync(this, pedido, (CancellationSignal) null, ex,
                new CredentialManagerCallback<GetCredentialResponse, GetCredentialException>() {
                    @Override
                    public void onResult(GetCredentialResponse r) {
                        try {
                            Credential c = r.getCredential();
                            if (c instanceof CustomCredential
                                    && GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL.equals(c.getType())) {
                                GoogleIdTokenCredential g = GoogleIdTokenCredential.createFrom(((CustomCredential) c).getData());
                                jsGoogle("googleToken", g.getIdToken());
                            } else {
                                jsGoogle("googleErro", "tipo inesperado");
                            }
                        } catch (Exception e) {
                            jsGoogle("googleErro", String.valueOf(e));
                        }
                    }
                    @Override
                    public void onError(GetCredentialException e) {
                        jsGoogle("googleErro", e.getClass().getSimpleName() + ": " + e.getMessage());
                    }
                });
        } catch (Exception e) {
            jsGoogle("googleErro", String.valueOf(e));
        }
    }

    // ---------- Volta do login com Google (feito no navegador) ----------
    private String loginPendente = null;

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        tratarLink(intent);
        entregarLogin();
    }

    private void tratarLink(Intent i) {
        if (i == null) return;
        Uri u = i.getData();
        if (u == null || !"minhascontas".equals(u.getScheme())) return;
        String r = u.getQueryParameter("r");
        String e = u.getQueryParameter("e");
        if (r == null || r.isEmpty()) return;
        loginPendente = "window.googleVoltou&&window.googleVoltou(" + JSONObject.quote(r) + "," + JSONObject.quote(e == null ? "" : e) + ")";
        i.setData(null);
    }

    private void entregarLogin() {
        if (loginPendente == null || web == null) return;
        String js = loginPendente;
        loginPendente = null;
        web.evaluateJavascript(js, null);
    }

    // ---------- Trava por digital ----------
    private boolean travaAtiva() { return getSharedPreferences("config", MODE_PRIVATE).getBoolean("trava", false); }
    private void salvarTrava(boolean v) { getSharedPreferences("config", MODE_PRIVATE).edit().putBoolean("trava", v).apply(); }

    @Override
    protected void onStop() { super.onStop(); if (!pedindo) saiuEm = System.currentTimeMillis(); }

    @Override
    protected void onRestart() {
        super.onRestart();
        // Voltou depois de mais de 1 minuto fora: pede a digital de novo
        if (travaAtiva() && !pedindo && saiuEm > 0 && System.currentTimeMillis() - saiuEm > 60000) {
            web.setVisibility(View.INVISIBLE);
            pedirDigital(false);
        }
    }

    private void avisarPagina(boolean ok, String msg) {
        web.evaluateJavascript("window.travaResultado&&travaResultado(" + ok + "," + JSONObject.quote(msg == null ? "" : msg) + ")", null);
    }

    /** ativando=true: o usuário está ligando a trava (não fecha o app se cancelar). */
    private void pedirDigital(final boolean ativando) {
        if (Build.VERSION.SDK_INT < 28) {
            web.setVisibility(View.VISIBLE);
            if (ativando) avisarPagina(false, "este Android é antigo demais para a trava por digital");
            return;
        }
        pedindo = true;
        BiometricPrompt.Builder b = new BiometricPrompt.Builder(this)
                .setTitle("Minhas Contas")
                .setSubtitle(ativando ? "Confirme sua digital para ligar a trava" : "Use sua digital para entrar");
        if (Build.VERSION.SDK_INT >= 30) {
            b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK
                    | BiometricManager.Authenticators.DEVICE_CREDENTIAL);
        } else if (Build.VERSION.SDK_INT == 29) {
            b.setDeviceCredentialAllowed(true);
        } else {
            b.setNegativeButton("Cancelar", getMainExecutor(), (d, w) -> {
                pedindo = false;
                if (ativando) { web.setVisibility(View.VISIBLE); avisarPagina(false, "cancelado"); }
                else finish();
            });
        }
        b.build().authenticate(new CancellationSignal(), getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
            @Override
            public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) {
                pedindo = false; saiuEm = 0;
                web.setVisibility(View.VISIBLE);
                if (ativando) { salvarTrava(true); avisarPagina(true, ""); }
            }

            @Override
            public void onAuthenticationError(int codigo, CharSequence msg) {
                pedindo = false;
                boolean semDigital = codigo == BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS
                        || codigo == BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT
                        || codigo == BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE
                        || (Build.VERSION.SDK_INT >= 29 && codigo == BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL);
                if (ativando) {
                    web.setVisibility(View.VISIBLE);
                    avisarPagina(false, semDigital ? "cadastre uma digital ou senha de tela nas configurações do celular" : String.valueOf(msg));
                } else if (semDigital) {
                    // Sem digital/senha cadastrada no celular: não deixa o usuário trancado do lado de fora
                    web.setVisibility(View.VISIBLE);
                } else {
                    finish();
                }
            }
        });
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == ESCOLHER_ARQUIVO && retornoArquivo != null) {
            Uri[] r = null;
            if (res == RESULT_OK && data != null && data.getData() != null) r = new Uri[]{data.getData()};
            retornoArquivo.onReceiveValue(r);
            retornoArquivo = null;
            return;
        }
        super.onActivityResult(req, res, data);
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    private static final String NOME_BACKUP = "MinhasContas-backup.json";

    // Android 9 ou anterior precisa de permissão para mexer na pasta Download
    private boolean temPermissao() {
        if (Build.VERSION.SDK_INT >= 29) return true;
        if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) return true;
        runOnUiThread(() -> requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 2));
        return false;
    }

    // Procura o backup que este app já salvou na pasta Download (Android 10+)
    @android.annotation.TargetApi(29)
    private Uri acharBackup() {
        ContentResolver cr = getContentResolver();
        Uri col = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
        try (Cursor c = cr.query(col, new String[]{MediaStore.Downloads._ID},
                MediaStore.Downloads.DISPLAY_NAME + "=?", new String[]{NOME_BACKUP},
                MediaStore.Downloads.DATE_MODIFIED + " DESC")) {
            if (c != null && c.moveToFirst()) return ContentUris.withAppendedId(col, c.getLong(0));
        } catch (Exception ignored) { }
        return null;
    }

    private static String lerTudo(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    class Ponte {
        @JavascriptInterface
        public void loginGoogle() { runOnUiThread(() -> iniciarGoogle()); }

        @JavascriptInterface
        public void abrirNavegador(String url) {
            try {
                Intent it = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                it.addCategory(Intent.CATEGORY_BROWSABLE);
                startActivity(it);
            } catch (Exception e) { }
        }

        @JavascriptInterface
        public boolean travaDisponivel() { return Build.VERSION.SDK_INT >= 28; }

        @JavascriptInterface
        public boolean travaAtiva() { return MainActivity.this.travaAtiva(); }

        @JavascriptInterface
        public void ativarTrava() { runOnUiThread(() -> pedirDigital(true)); }

        @JavascriptInterface
        public void desativarTrava() { salvarTrava(false); }

        @JavascriptInterface
        public String salvarBackup(String texto) {
            try {
                byte[] dados = texto.getBytes(StandardCharsets.UTF_8);
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentResolver cr = getContentResolver();
                    Uri uri = acharBackup();
                    if (uri == null) {
                        ContentValues v = new ContentValues();
                        v.put(MediaStore.Downloads.DISPLAY_NAME, NOME_BACKUP);
                        v.put(MediaStore.Downloads.MIME_TYPE, "application/json");
                        v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                        uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                    }
                    if (uri == null) return "pasta Download indisponível";
                    try (OutputStream os = cr.openOutputStream(uri, "wt")) { os.write(dados); }
                } else {
                    if (!temPermissao()) return "permissao";
                    File pasta = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                    pasta.mkdirs();
                    try (FileOutputStream os = new FileOutputStream(new File(pasta, NOME_BACKUP), false)) { os.write(dados); }
                }
                return "ok";
            } catch (Exception e) {
                return String.valueOf(e.getMessage());
            }
        }

        @JavascriptInterface
        public String lerBackup() {
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    Uri uri = acharBackup();
                    if (uri == null) return "";
                    try (InputStream in = getContentResolver().openInputStream(uri)) { return lerTudo(in); }
                } else {
                    if (!temPermissao()) return "permissao";
                    File f = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), NOME_BACKUP);
                    if (!f.exists()) return "";
                    try (InputStream in = new FileInputStream(f)) { return lerTudo(in); }
                }
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public void copiar(String texto) {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("Minhas Contas", texto));
        }

        @JavascriptInterface
        public void compartilhar(String texto) {
            runOnUiThread(() -> {
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_SUBJECT, "Backup Minhas Contas");
                i.putExtra(Intent.EXTRA_TEXT, texto);
                try {
                    startActivity(Intent.createChooser(i, "Guardar backup em…"));
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "Nenhum app para compartilhar", Toast.LENGTH_SHORT).show();
                }
            });
        }
    }
}
