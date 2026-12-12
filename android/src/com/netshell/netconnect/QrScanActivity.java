package com.netshell.netconnect;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.Camera;
import android.os.Bundle;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Scans the QR code the computer draws, so nobody has to read a code across the room or type an
 * address. The camera is the phone's own, through the API every Android build still carries, and
 * ZXing reads the frames, so the app needs no second app and no camera library beside it.
 *
 * The scan answers with the text only: whether it is a pairing link or a plain address is the
 * caller's business.
 */
public class QrScanActivity extends Activity implements SurfaceHolder.Callback, Camera.PreviewCallback {
  static final String EXTRA_TEXT = "text";
  private static final int ASK_FOR_CAMERA = 7;

  private SurfaceView view;
  private Camera camera;
  private MultiFormatReader reader;
  private boolean busy = false;
  private boolean done = false;

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);

    FrameLayout frame = new FrameLayout(this);
    view = new SurfaceView(this);
    view.getHolder().addCallback(this);
    frame.addView(view);

    TextView hint = new TextView(this);
    hint.setText(R.string.scan_hint);
    hint.setTextColor(0xFFFFFFFF);
    hint.setTextSize(15);
    hint.setGravity(Gravity.CENTER);
    hint.setBackgroundColor(0x66000000);
    hint.setPadding(24, 24, 24, 24);
    FrameLayout.LayoutParams params =
        new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
    params.gravity = Gravity.BOTTOM;
    frame.addView(hint, params);
    setContentView(frame);

    Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
    hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
    reader = new MultiFormatReader();
    reader.setHints(hints);
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
      requestPermissions(new String[] {Manifest.permission.CAMERA}, ASK_FOR_CAMERA);
      return;
    }
    startCamera();
  }

  @Override
  public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
    if (code != ASK_FOR_CAMERA) return;
    if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
      startCamera();
      return;
    }
    // Without the camera there is nothing here to do; the address field is still behind this screen.
    finish();
  }

  private void startCamera() {
    if (camera != null) return;
    try {
      camera = Camera.open();
    } catch (Exception error) {
      finish();
      return;
    }
    Camera.Parameters parameters = camera.getParameters();
    // A small picture decodes as well as a big one and arrives faster: the code is printed, not
    // photographed.
    Camera.Size best = null;
    for (Camera.Size size : parameters.getSupportedPreviewSizes()) {
      if (size.width > 1280) continue;
      if (best == null || size.width * size.height > best.width * best.height) best = size;
    }
    if (best != null) parameters.setPreviewSize(best.width, best.height);
    List<String> focus = parameters.getSupportedFocusModes();
    if (focus != null && focus.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE)) {
      parameters.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
    }
    camera.setParameters(parameters);
    camera.setDisplayOrientation(90);
    camera.setPreviewCallback(this);
    try {
      camera.setPreviewDisplay(view.getHolder());
      camera.startPreview();
    } catch (Exception error) {
      stopCamera();
      finish();
    }
  }

  private void stopCamera() {
    if (camera == null) return;
    try {
      camera.setPreviewCallback(null);
      camera.stopPreview();
      camera.release();
    } catch (Exception ignored) {
    }
    camera = null;
  }

  @Override
  public void onPreviewFrame(byte[] data, Camera source) {
    if (busy || done || data == null || source == null) return;
    busy = true;
    try {
      Camera.Size size = source.getParameters().getPreviewSize();
      PlanarYUVLuminanceSource image =
          new PlanarYUVLuminanceSource(data, size.width, size.height, 0, 0, size.width, size.height, false);
      Result result = reader.decodeWithState(new BinaryBitmap(new HybridBinarizer(image)));
      String text = result == null ? "" : result.getText();
      if (!text.isEmpty()) {
        done = true;
        Intent answer = new Intent();
        answer.putExtra(EXTRA_TEXT, text);
        setResult(RESULT_OK, answer);
        finish();
      }
    } catch (Exception notDecoded) {
      // Most frames hold no code. That is the normal case, not a problem to report.
    } finally {
      busy = false;
    }
  }

  @Override
  public void surfaceCreated(SurfaceHolder holder) {
    if (camera != null) {
      try {
        camera.setPreviewDisplay(holder);
      } catch (Exception ignored) {
      }
    }
  }

  @Override
  public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
    if (camera != null) startPreviewSafely();
  }

  private void startPreviewSafely() {
    try {
      camera.startPreview();
    } catch (Exception ignored) {
    }
  }

  @Override
  public void surfaceDestroyed(SurfaceHolder holder) {
    stopCamera();
  }

  @Override
  protected void onPause() {
    super.onPause();
    stopCamera();
  }

  @Override
  protected void onDestroy() {
    stopCamera();
    super.onDestroy();
  }
}
