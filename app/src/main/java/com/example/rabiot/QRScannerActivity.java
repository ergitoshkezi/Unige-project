package com.example.rabiot;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Environment;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.google.zxing.ResultPoint;
import com.journeyapps.barcodescanner.BarcodeCallback;
import com.journeyapps.barcodescanner.BarcodeResult;
import com.journeyapps.barcodescanner.DecoratedBarcodeView;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.List;

public class QRScannerActivity extends AppCompatActivity {
    private static final String TAG = "QRScannerActivity";
    private static final int CAMERA_PERMISSION_REQUEST = 100;

    private DecoratedBarcodeView barcodeView;
    private boolean isScanning = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_qr_scanner);

        barcodeView = findViewById(R.id.barcode_scanner);

        // Check camera permission
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.CAMERA},
                    CAMERA_PERMISSION_REQUEST);
        } else {
            startScanning();
        }
    }

    private void startScanning() {
        if (isScanning) return;

        barcodeView.decodeContinuous(new BarcodeCallback() {
            @Override
            public void barcodeResult(BarcodeResult result) {
                if (result != null && result.getText() != null) {
                    // Stop scanning to prevent multiple reads
                    barcodeView.pause();
                    isScanning = false;

                    // Process the scanned QR code
                    String qrData = result.getText();
                    Log.d(TAG, "QR Code scanned: " + qrData);

                    processQRCode(qrData);
                }
            }

            @Override
            public void possibleResultPoints(List<ResultPoint> resultPoints) {
                // Optional: Can be used to draw points on screen
            }
        });

        isScanning = true;
    }

    /**
     * Process the scanned QR code data
     * Expected format: {"email":"user@example.com","password":"userpass"}
     */
    private void processQRCode(String qrData) {
        try {
            // Parse JSON from QR code
            JSONObject jsonData = new JSONObject(qrData);
            String email = jsonData.optString("email");
            String password = jsonData.optString("password");

            if (email.isEmpty() || password.isEmpty()) {
                Toast.makeText(this, "Invalid QR Code: Missing email or password", Toast.LENGTH_LONG).show();
                finish();
                return;
            }

            // Update login.json file
            boolean success = updateLoginFile(email, password);

            if (success) {
                Toast.makeText(this, "Login credentials updated!\nEmail: " + email, Toast.LENGTH_LONG).show();
                Log.d(TAG, "Login file updated successfully");

                // Return to MainActivity and trigger authentication
                setResult(RESULT_OK);
                finish();
            } else {
                Toast.makeText(this, "Error updating login file", Toast.LENGTH_SHORT).show();
                finish();
            }

        } catch (JSONException e) {
            Log.e(TAG, "Error parsing QR code JSON", e);
            Toast.makeText(this, "Invalid QR Code format", Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    /**
     * Update the login.json file with new credentials
     */
    private boolean updateLoginFile(String email, String password) {
        try {
            // Path: Downloads/Rabiot/login.json
            File rabiotDir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), "Rabiot");

            if (!rabiotDir.exists()) {
                rabiotDir.mkdirs();
            }

            File loginJsonFile = new File(rabiotDir, "login.json");

            // Write JSON data
            JSONObject loginJson = new JSONObject();
            loginJson.put("email", email);
            loginJson.put("password", password);

            FileWriter writer = new FileWriter(loginJsonFile, false); // Overwrite
            writer.write(loginJson.toString(2)); // Pretty print with indent
            writer.close();

            Log.d(TAG, "Login file updated at: " + loginJsonFile.getAbsolutePath());
            return true;

        } catch (IOException | JSONException e) {
            Log.e(TAG, "Error updating login file", e);
            return false;
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (requestCode == CAMERA_PERMISSION_REQUEST) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startScanning();
            } else {
                Toast.makeText(this, "Camera permission required to scan QR code", Toast.LENGTH_SHORT).show();
                finish();
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (barcodeView != null) {
            barcodeView.resume();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (barcodeView != null) {
            barcodeView.pause();
        }
    }
}
