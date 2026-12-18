package com.netstar.remote;

// NetStar Remote for Android: a WebView around the page NetStar Shell serves on the local network, with a
// small bridge for notifications and the phone's own apps.
//
// The app opens straight onto the remote: it scans the Wi-Fi for NetStar Shell computers (Discovery),
// opens the first one that answers, and scans again when that computer cannot be reached. No code
// is typed and no address is entered. If the phone's camera opens a netstar-remote://pair link from the
// computer's QR code, the address in the link is used the same way.

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Base64;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {
  // Shared with NotificationRelay: where the computer is, and the token it posts notifications with.
  static final String PREFS = "netstar-remote";
  static final String ADDRESS = "address";
  static final String TOKEN = "token";
  private static final int BACKGROUND = 0xFF0F1012;
  private static final int INK = 0xFFF2F3F5;
  private static final int MUTED = 0xFF9AA2AD;
  private static final String LAUNCHER_SETTINGS = "content://com.netstar.launcher.settings";
  private static final String METHOD_GET_PALETTE = "get_palette";
  private static final String RESULT_PALETTE = "palette";

  private WebView web;
  // A scan runs on its own thread. It stays true while the scan is wanted, so the activity can stop
  // it when it goes away and a late answer does not open a page on a gone screen.
  private volatile boolean scanning = false;

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    Window window = getWindow();
    window.setStatusBarColor(BACKGROUND);
    window.setNavigationBarColor(BACKGROUND);

    // A QR code from the computer opens this app directly with its address.
    if (openFromIntent(getIntent())) return;
    search();
  }

  // netstar-remote://pair?address=<encoded address>
  private boolean openFromIntent(Intent intent) {
    Uri data = intent == null ? null : intent.getData();
    if (data == null || !"netstar-remote".equals(data.getScheme())) return false;
    String address = tidy(data.getQueryParameter("address"));
    if (address.isEmpty()) return false;
    open(address);
    return true;
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    openFromIntent(intent);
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

  /** Reads the theme colour selected in NetStar Launcher, or an empty string when unavailable. */
  private String launcherPalette() {
    try {
      Bundle result =
          getContentResolver().call(Uri.parse(LAUNCHER_SETTINGS), METHOD_GET_PALETTE, null, null);
      if (result != null) {
        String hex = result.getString(RESULT_PALETTE, "");
        if (hex != null && hex.matches("^#[0-9a-fA-F]{6}$")) return hex.toLowerCase();
      }
    } catch (Exception ignored) {
      // Launcher is not installed or is an older version.
    }
    return "";
  }

  /** Looks for NetStar Shell on this Wi-Fi and opens the first computer that answers. */
  private void search() {
    showSearching();
    if (scanning) return;
    scanning = true;
    new Thread(
            new Runnable() {
              @Override
              public void run() {
                while (scanning) {
                  List<Discovery.Found> found = Discovery.find();
                  if (!scanning) return;
                  if (found.isEmpty()) {
                    // A network with no answer yet is asked again after a short rest, so the scan
                    // does not keep the phone busy when there is no Wi-Fi at all.
                    try {
                      Thread.sleep(400);
                    } catch (InterruptedException stop) {
                      return;
                    }
                    continue;
                  }
                  // The computer this phone used before is preferred when more than one answers.
                  String saved = prefs().getString(ADDRESS, "");
                  Discovery.Found pick = found.get(0);
                  for (Discovery.Found entry : found) {
                    if (entry.address.equals(saved)) {
                      pick = entry;
                      break;
                    }
                  }
                  final String address = pick.address;
                  scanning = false;
                  runOnUiThread(
                      new Runnable() {
                        @Override
                        public void run() {
                          if (!isFinishing()) open(address);
                        }
                      });
                  return;
                }
              }
            })
        .start();
  }

  // What the screen shows while no computer has answered: a spinner and one line, with no buttons.
  private void showSearching() {
    LinearLayout column = new LinearLayout(this);
    column.setOrientation(LinearLayout.VERTICAL);
    column.setBackgroundColor(BACKGROUND);
    column.setGravity(Gravity.CENTER);
    column.setPadding(dp(24), dp(24), dp(24), dp(24));

    column.addView(new ProgressBar(this));

    TextView title = new TextView(this);
    title.setText(R.string.searching);
    title.setTextColor(INK);
    title.setTextSize(20);
    title.setGravity(Gravity.CENTER);
    title.setPadding(0, dp(20), 0, dp(8));
    column.addView(title);

    TextView hint = new TextView(this);
    hint.setText(R.string.searching_hint);
    hint.setTextColor(MUTED);
    hint.setTextSize(14);
    hint.setGravity(Gravity.CENTER);
    column.addView(hint);

    setContentView(column);
  }

  private void open(String address) {
    scanning = false;
    remember(address);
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
      web.addJavascriptInterface(new Bridge(), "NetStarRemote");
      web.setWebViewClient(
          new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
              // The NetStar Shell page is the app; its links stay inside it.
              return false;
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
              // The computer is gone or this is another network: look for it again.
              if (request.isForMainFrame()) search();
            }
          });
    }
    if (web.getParent() instanceof ViewGroup) ((ViewGroup) web.getParent()).removeView(web);
    setContentView(web);
    web.loadUrl(address);
  }

  /** What the page may ask the app itself for. Runs off the UI thread, so UI work is posted. */
  public class Bridge {
    @JavascriptInterface
    public String getPalette() {
      return launcherPalette();
    }

    @JavascriptInterface
    public boolean notificationsEnabled() {
      String enabled = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
      return enabled != null && enabled.contains(getPackageName());
    }

    /**
     * The device token, handed over by the page once it has one. The background relay posts with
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

    /**
     * Every app with an icon in the drawer, as a JSON array: its name, its package and its icon as
     * a small PNG data URL. This app is left out: it is what is showing the list. A browser has no
     * bridge, so the page asks nothing there.
     */
    @JavascriptInterface
    public String listApps() {
      PackageManager manager = getPackageManager();
      Intent intent = new Intent(Intent.ACTION_MAIN);
      intent.addCategory(Intent.CATEGORY_LAUNCHER);
      List<ResolveInfo> found = manager.queryIntentActivities(intent, 0);
      List<JSONObject> entries = new ArrayList<JSONObject>();
      for (ResolveInfo info : found) {
        ActivityInfo app = info.activityInfo;
        if (app == null || getPackageName().equals(app.packageName)) continue;
        try {
          JSONObject entry = new JSONObject();
          CharSequence label = info.loadLabel(manager);
          entry.put("label", label == null ? app.packageName : label.toString());
          entry.put("package", app.packageName);
          entry.put("icon", iconData(info.loadIcon(manager)));
          entries.add(entry);
        } catch (Exception error) {
          // One odd entry is left out; the rest of the list still fills.
        }
      }
      Collections.sort(
          entries,
          new Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject a, JSONObject b) {
              return a.optString("label").compareToIgnoreCase(b.optString("label"));
            }
          });
      return new JSONArray(entries).toString();
    }

    /** Opens one app by its package, the way a tap on its icon would. */
    @JavascriptInterface
    public boolean openApp(final String packageName) {
      final Intent launch =
          getPackageManager().getLaunchIntentForPackage(packageName == null ? "" : packageName);
      if (launch == null) return false;
      launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
      runOnUiThread(
          new Runnable() {
            @Override
            public void run() {
              try {
                startActivity(launch);
              } catch (Exception error) {
                // An app that has just been removed has nothing left to open.
              }
            }
          });
      return true;
    }

    /**
     * The NetStar Shell computers that answer on this Wi-Fi, as a JSON array: each one's name and
     * address. The call blocks while the probe waits for answers, so the page asks on its own
     * thread and shows a searching line first.
     */
    @JavascriptInterface
    public String findComputers() {
      List<Discovery.Found> found = Discovery.find();
      JSONArray entries = new JSONArray();
      for (Discovery.Found entry : found) {
        try {
          JSONObject row = new JSONObject();
          row.put("name", entry.name);
          row.put("address", entry.address);
          entries.put(row);
        } catch (Exception ignored) {
          // One malformed answer is left out; the rest of the list still fills.
        }
      }
      return entries.toString();
    }

    /** Opens another computer's page in this app, and remembers it for the notification relay. */
    @JavascriptInterface
    public boolean openComputer(final String address) {
      final String target = tidy(address);
      if (target.isEmpty()) return false;
      runOnUiThread(
          new Runnable() {
            @Override
            public void run() {
              open(target);
            }
          });
      return true;
    }

    // A launcher icon as a 48 px PNG data URL, so the page can draw it with one <img>.
    private String iconData(Drawable drawable) {
      int size = dp(48);
      Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
      Canvas canvas = new Canvas(bitmap);
      drawable.setBounds(0, 0, size, size);
      drawable.draw(canvas);
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
      return "data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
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
      web.evaluateJavascript(
          "window.netstarRemoteRenderNotifications&&window.netstarRemoteRenderNotifications();"
              + "window.netstarRemoteApplyTheme&&window.netstarRemoteApplyTheme()",
          null);
    }
  }

  @Override
  protected void onDestroy() {
    scanning = false;
    if (web != null) {
      web.destroy();
    }
    web = null;
    super.onDestroy();
  }
}
