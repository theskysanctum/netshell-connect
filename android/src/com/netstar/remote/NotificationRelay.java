package com.netstar.remote;

// Forwards this phone's notifications to the paired computer on its own, one small HTTP request each,
// so they still arrive while the app is in the background or closed. Android binds this service
// whenever a notification is posted — but only after the user grants notification access in
// Settings; without that nothing here runs.
//
// It used to evaluate JavaScript in the page's WebView, which meant nothing was relayed once that
// WebView was gone (the activity closed, or Android reclaiming it while the app sat in the
// background). Posting to the computer's /notify endpoint has no such dependency: the address and
// the pairing token come from the app's own settings, and the request is finished in a few
// milliseconds.

import android.app.Notification;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class NotificationRelay extends NotificationListenerService {
  // One request at a time, off the main thread: a burst of notifications keeps its order.
  private static final ExecutorService SENDER = Executors.newSingleThreadExecutor();

  @Override
  public void onNotificationPosted(StatusBarNotification posted) {
    if (posted == null) return;

    String pkg = posted.getPackageName();
    // NetStar Remote's own notifications and anything still on screen (music, calls) would loop or chatter.
    if (pkg == null || pkg.equals(getPackageName()) || posted.isOngoing()) return;

    Notification notification = posted.getNotification();
    if (notification == null || (notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;

    Bundle extras = notification.extras;
    if (extras == null) return;

    String title = clip(text(extras.getCharSequence(Notification.EXTRA_TITLE)), 80);
    String body = clip(text(extras.getCharSequence(Notification.EXTRA_BIG_TEXT)), 200);
    if (body.isEmpty()) body = clip(text(extras.getCharSequence(Notification.EXTRA_TEXT)), 200);
    if (title.isEmpty() && body.isEmpty()) return;

    send(label(pkg), title, body);
  }

  private void send(String app, String title, String text) {
    SharedPreferences prefs = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE);
    String address = prefs.getString(MainActivity.ADDRESS, "");
    String token = prefs.getString(MainActivity.TOKEN, "");
    // Not paired yet, or paired before this build existed: the page writes the token the first time
    // it is open with a pairing, and from then on this works with the app closed.
    if (address.isEmpty() || token.isEmpty()) return;

    String line = app.isEmpty() ? title : app + ": " + (title.isEmpty() ? "Notification" : title);
    final String target = address + "notify";
    final String payload =
        "{\"token\":"
            + quote(token)
            + ",\"title\":"
            + quote(clip(line, 64))
            + ",\"text\":"
            + quote(text)
            + "}";

    SENDER.execute(
        new Runnable() {
          @Override
          public void run() {
            post(target, payload);
          }
        });
  }

  private void post(String target, String payload) {
    HttpURLConnection link = null;
    try {
      byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
      link = (HttpURLConnection) new URL(target).openConnection();
      link.setConnectTimeout(4000);
      link.setReadTimeout(4000);
      link.setRequestMethod("POST");
      link.setDoOutput(true);
      link.setFixedLengthStreamingMode(bytes.length);
      link.setRequestProperty("Content-Type", "application/json; charset=utf-8");
      OutputStream out = link.getOutputStream();
      out.write(bytes);
      out.close();
      link.getResponseCode();
    } catch (Exception error) {
      // The computer being away is normal: the notification is simply not relayed.
    } finally {
      if (link != null) link.disconnect();
    }
  }

  private static String text(CharSequence value) {
    return value == null ? "" : value.toString().trim();
  }

  private static String clip(String value, int max) {
    return value.length() <= max ? value : value.substring(0, max - 1) + "…";
  }

  private String label(String pkg) {
    try {
      PackageManager manager = getPackageManager();
      ApplicationInfo info = manager.getApplicationInfo(pkg, 0);
      return manager.getApplicationLabel(info).toString();
    } catch (Exception error) {
      return pkg;
    }
  }

  // A JSON string literal, so a notification full of quotes and newlines cannot break the request.
  private static String quote(String value) {
    StringBuilder out = new StringBuilder("\"");
    for (int index = 0; index < value.length(); index += 1) {
      char letter = value.charAt(index);
      if (letter == '"') out.append("\\\"");
      else if (letter == '\\') out.append("\\\\");
      else if (letter == '\n') out.append("\\n");
      else if (letter == '\r') out.append("\\r");
      else if (letter == '\t') out.append("\\t");
      else if (letter < 0x20) out.append(String.format("\\u%04x", (int) letter));
      else out.append(letter);
    }
    return out.append('"').toString();
  }
}
