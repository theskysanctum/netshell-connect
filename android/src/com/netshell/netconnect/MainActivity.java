package com.netshell.netconnect;

// NetConnect for Android: a WebView around the page NetShell serves on the local network. An app is
// allowed to talk cleartext to a LAN address, which is what makes this possible without a
// certificate; the page itself is the same one the phone's browser opens.
//
// The first run offers three ways to reach the computer, because typing an address is the tedious
// one: find it on the network (Discovery), scan the QR code the computer draws, or type the address
// by hand. If the computer cannot be reached — a new IP after a router restart, or NetShell not
// running — the setup screen comes back with the old address already in the field.

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.graphics.Color;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

public class MainActivity extends Activity {
  // Shared with NotificationRelay: where the computer is, and the token it posts notifications with.
  static final String PREFS = "netconnect";
  static final String ADDRESS = "address";
  static final String TOKEN = "token";
  private static final int SCAN = 9;
  private static final int BACKGROUND = 0xFF0F1012;
  private static final int INK = 0xFFF2F3F5;
  private static final int MUTED = 0xFF9AA2AD;
  private static final int PROBLEM = 0xFFF87171;

  private WebView web;
  private String current = "";

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    Window window = getWindow();
    window.setStatusBarColor(BACKGROUND);
    window.setNavigationBarColor(BACKGROUND);

    // A QR code from the computer opens this app directly with both the address and the code.
    if (openFromIntent(getIntent())) return;

    String saved = prefs().getString(ADDRESS, "");
    if (saved.isEmpty()) showSetup(getString(R.string.default_address), "", false);
    else open(saved);
  }

  // netconnect://pair?address=<encoded address>&code=<six digits>
  private boolean openFromIntent(Intent intent) {
    Uri data = intent == null ? null : intent.getData();
    if (data == null || !"netconnect".equals(data.getScheme())) return false;
    return openPairLink(data);
  }

  private boolean openPairLink(Uri data) {
    String address = tidy(data.getQueryParameter("address"));
    if (address.isEmpty()) return false;
    remember(address);
    String code = data.getQueryParameter("code");
    // The code goes in the query, not the fragment: a different query makes the WebView load the
    // page again, while a fragment alone would only change the address of the page already there.
    open(code != null && code.matches("\\d{6}") ? address + "?code=" + code : address);
    return true;
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    openFromIntent(intent);
  }

  /**
   * Whatever a scanned code said: a pairing link from the computer, a plain address, or something
   * this app has no use for, which comes back to the setup screen with a sentence saying so.
   */
  private void openFromLink(String raw) {
    String text = raw == null ? "" : raw.trim();
    Uri data = Uri.parse(text);
    if ("netconnect".equals(data.getScheme()) && openPairLink(data)) return;
    String address = tidy(text);
    if (address.startsWith("http://") || address.startsWith("https://")) {
      remember(address);
      open(address);
      return;
    }
    showSetup(getString(R.string.default_address), getString(R.string.not_a_code), true);
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request != SCAN || result != RESULT_OK || data == null) return;
    openFromLink(data.getStringExtra(QrScanActivity.EXTRA_TEXT));
  }

  private SharedPreferences prefs() {
    return getSharedPreferences(PREFS, MODE_PRIVATE);
  }

  private int dp(int value) {
    return Math.round(value * getResources().getDisplayMetrics().density);
  }

  private void remember(String address) {
    prefs().edit().putString(ADDRESS, address).apply();
  }

  private String tidy(String input) {
    String address = input == null ? "" : input.trim();
    if (address.isEmpty()) return "";
    if (!address.startsWith("http://") && !address.startsWith("https://")) address = "http://" + address;
    if (!address.endsWith("/")) address = address + "/";
    return address;
  }

  private void open(String address) {
    current = address;
    if (web == null) {
      web = new WebView(this);
      WebSettings settings = web.getSettings();
      settings.setJavaScriptEnabled(true);
      settings.setDomStorageEnabled(true);
      settings.setBuiltInZoomControls(false);
      settings.setDisplayZoomControls(false);
      settings.setSupportZoom(false);
      web.setBackgroundColor(BACKGROUND);
      // The page asks for notification access through this; the relay pushes what arrives back in.
      web.addJavascriptInterface(new Bridge(), "NetConnect");
      web.setWebViewClient(
          new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
              // The NetShell page is the app; its links stay inside it.
              return false;
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
              if (request.isForMainFrame()) showSetup(current, getString(R.string.unreachable), true);
            }
          });
    }
    if (web.getParent() instanceof ViewGroup) ((ViewGroup) web.getParent()).removeView(web);
    setContentView(web);
    web.loadUrl(address);
  }

  /**
   * The way in, three of them: find the computer on this Wi-Fi, scan the code the computer draws, or
   * type the address. Discovery and the code are offered first; the field is one press away so it is
   * still there on a network that will not pass broadcasts.
   */
  private void showSetup(String prefill, String message, boolean manualOpen) {
    LinearLayout column = new LinearLayout(this);
    column.setOrientation(LinearLayout.VERTICAL);
    column.setBackgroundColor(BACKGROUND);
    column.setGravity(Gravity.CENTER_VERTICAL);
    column.setPadding(dp(24), dp(24), dp(24), dp(24));

    TextView title = new TextView(this);
    title.setText(R.string.setup_title);
    title.setTextColor(INK);
    title.setTextSize(24);
    column.addView(title);

    TextView hint = new TextView(this);
    hint.setText(R.string.setup_hint);
    hint.setTextColor(MUTED);
    hint.setTextSize(14);
    hint.setPadding(0, dp(12), 0, dp(4));
    column.addView(hint);

    final LinearLayout results = new LinearLayout(this);
    results.setOrientation(LinearLayout.VERTICAL);
    final TextView looking = new TextView(this);
    looking.setText(R.string.looking);
    looking.setTextColor(MUTED);
    looking.setTextSize(13);
    looking.setPadding(0, dp(8), 0, 0);
    looking.setVisibility(View.GONE);

    Button find = new Button(this);
    find.setText(R.string.find_computer);
    find.setOnClickListener(
        new View.OnClickListener() {
          @Override
          public void onClick(View view) {
            // The search waits for answers from the network, so it never runs on the UI thread.
            looking.setVisibility(View.VISIBLE);
            results.removeAllViews();
            find.setEnabled(false);
            new Thread(
                    new Runnable() {
                      @Override
                      public void run() {
                        final List<Discovery.Found> found = Discovery.find();
                        runOnUiThread(
                            new Runnable() {
                              @Override
                              public void run() {
                                find.setEnabled(true);
                                looking.setVisibility(View.GONE);
                                showFound(results, found);
                              }
                            });
                      }
                    })
                .start();
          }
        });
    column.addView(find, blockParams());

    Button scan = new Button(this);
    scan.setText(R.string.scan_qr);
    scan.setOnClickListener(
        new View.OnClickListener() {
          @Override
          public void onClick(View view) {
            startActivityForResult(new Intent(MainActivity.this, QrScanActivity.class), SCAN);
          }
        });
    column.addView(scan, blockParams());
    column.addView(looking);
    column.addView(results);

    if (message != null && !message.isEmpty()) {
      TextView note = new TextView(this);
      note.setText(message);
      note.setTextColor(PROBLEM);
      note.setTextSize(13);
      note.setPadding(0, dp(8), 0, 0);
      column.addView(note);
    }

    final LinearLayout manual = buildManual(prefill);
    manual.setVisibility(manualOpen ? View.VISIBLE : View.GONE);

    Button type = new Button(this);
    type.setText(R.string.type_address);
    type.setOnClickListener(
        new View.OnClickListener() {
          @Override
          public void onClick(View view) {
            manual.setVisibility(manual.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
          }
        });
    column.addView(type, blockParams());
    column.addView(manual);

    // A short phone is still a phone: the whole screen scrolls rather than losing its lowest button.
    ScrollView scroller = new ScrollView(this);
    scroller.setBackgroundColor(BACKGROUND);
    scroller.addView(column);
    setContentView(scroller);
  }

  // The address field and its button, kept together so the setup screen can show or hide them.
  private LinearLayout buildManual(String prefill) {
    LinearLayout block = new LinearLayout(this);
    block.setOrientation(LinearLayout.VERTICAL);

    final EditText field = new EditText(this);
    field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
    field.setText(prefill);
    field.setTextColor(INK);
    field.setSingleLine(true);
    block.addView(field);

    Button connect = new Button(this);
    connect.setText(R.string.connect);
    connect.setOnClickListener(
        new View.OnClickListener() {
          @Override
          public void onClick(View view) {
            String address = tidy(field.getText().toString());
            if (address.isEmpty()) return;
            remember(address);
            open(address);
          }
        });
    block.addView(connect, blockParams());
    return block;
  }

  // Each computer that answered becomes one button: its name, then the address it answered from.
  private void showFound(LinearLayout results, List<Discovery.Found> found) {
    if (found.isEmpty()) {
      TextView none = new TextView(this);
      none.setText(R.string.no_computers);
      none.setTextColor(MUTED);
      none.setTextSize(13);
      none.setPadding(0, dp(8), 0, 0);
      results.addView(none);
      return;
    }
    for (final Discovery.Found entry : found) {
      Button row = new Button(this);
      row.setAllCaps(false);
      row.setText(entry.name + "\n" + entry.address);
      row.setOnClickListener(
          new View.OnClickListener() {
            @Override
            public void onClick(View view) {
              remember(entry.address);
              open(entry.address);
            }
          });
      results.addView(row, blockParams());
    }
  }

  private LinearLayout.LayoutParams blockParams() {
    return new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
  }

  /** What the page may ask the app itself for. Runs off the UI thread, so UI work is posted. */
  public class Bridge {
    @JavascriptInterface
    public boolean notificationsEnabled() {
      String enabled = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
      return enabled != null && enabled.contains(getPackageName());
    }

    /**
     * The pairing token, handed over by the page once it has one. The background relay posts with
     * it, so notifications keep arriving after the page (and this activity) are gone. An empty
     * string forgets it, which is how forgetting the computer also stops the relaying.
     */
    @JavascriptInterface
    public void rememberToken(String token) {
      String value = token == null ? "" : token.trim();
      prefs().edit().putString(TOKEN, value).apply();
    }

    @JavascriptInterface
    public void enableNotifications() {
      runOnUiThread(
          new Runnable() {
            @Override
            public void run() {
              try {
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
              } catch (Exception error) {
                // An unusual build without that screen simply has nothing to open.
              }
            }
          });
    }
  }

  @Override
  public void onBackPressed() {
    // Back inside the app goes back in the page; at its start it leaves, as usual.
    if (web != null && web.getParent() != null && web.canGoBack()) {
      web.goBack();
      return;
    }
    super.onBackPressed();
  }

  @Override
  protected void onResume() {
    super.onResume();
    // Coming back from the notification-access screen, the page is asked to show the new state.
    if (web != null) {
      web.evaluateJavascript("window.netconnectRenderNotifications&&window.netconnectRenderNotifications()", null);
    }
  }

  @Override
  protected void onDestroy() {
    if (web != null) {
      web.destroy();
    }
    web = null;
    super.onDestroy();
  }
}
