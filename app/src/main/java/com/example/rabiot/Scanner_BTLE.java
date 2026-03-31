package com.example.rabiot;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.util.Log;

import java.util.List;

/**
 * Updated to use the modern BluetoothLeScanner (API 21+) for reliability.
 * Added ScanSettings for better device discovery.
 */
public class Scanner_BTLE {

    private static final String TAG = Scanner_BTLE.class.getSimpleName();

    private MainActivity ma;

    private BluetoothAdapter mBluetoothAdapter;
    private BluetoothLeScanner mBluetoothLeScanner;
    private boolean mScanning;
    private Handler mHandler;

    private long scanPeriod;
    private int signalStrength;

    public Scanner_BTLE(MainActivity mainActivity, long scanPeriod, int signalStrength) {
        ma = mainActivity;

        mHandler = new Handler();

        this.scanPeriod = scanPeriod;
        this.signalStrength = signalStrength;

        final BluetoothManager bluetoothManager =
                (BluetoothManager) ma.getSystemService(Context.BLUETOOTH_SERVICE);
        mBluetoothAdapter = bluetoothManager.getAdapter();
    }

    public boolean isScanning() {
        return mScanning;
    }

    public void start() {
        if (!Utils.checkBluetooth(mBluetoothAdapter)) {
            Utils.requestUserBluetooth(ma);
            ma.stopScan();
        } else {
            scanLeDevice(true);
        }
    }

    public void stop() {
        scanLeDevice(false);
    }

    @SuppressLint("MissingPermission")
    private void scanLeDevice(final boolean enable) {
        if (enable) {
            // Get a fresh scanner reference each time
            mBluetoothLeScanner = mBluetoothAdapter.getBluetoothLeScanner();

            if (mBluetoothLeScanner == null) {
                Log.e(TAG, "BluetoothLeScanner is null - Bluetooth may not be enabled");
                Utils.toast(ma.getApplicationContext(), "Bluetooth is not enabled");
                ma.stopScan();
                return;
            }

            Utils.toast(ma.getApplicationContext(), "Starting BLE scan...");
            Log.d(TAG, "BLE scan started");

            // Build ScanSettings for more reliable scanning
            ScanSettings.Builder settingsBuilder = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .setReportDelay(0); // Report results immediately

            ScanSettings scanSettings = settingsBuilder.build();

            // Stops scanning after a pre-defined scan period
            mHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    Utils.toast(ma.getApplicationContext(), "Stopping BLE scan...");
                    Log.d(TAG, "BLE scan stopped (timeout)");
                    mScanning = false;

                    if (mBluetoothLeScanner != null) {
                        try {
                            mBluetoothLeScanner.stopScan(mScanCallback);
                        } catch (Exception e) {
                            Log.e(TAG, "Error stopping scan", e);
                        }
                    }

                    ma.stopScan();
                }
            }, scanPeriod);

            mScanning = true;

            // Start scan with settings
            try {
                mBluetoothLeScanner.startScan(null, scanSettings, mScanCallback);
                Log.d(TAG, "Scan started successfully");
            } catch (Exception e) {
                Log.e(TAG, "Error starting scan: " + e.getMessage(), e);
                Utils.toast(ma.getApplicationContext(), "Scan failed: " + e.getMessage());
                mScanning = false;
            }
        } else {
            mScanning = false;
            if (mBluetoothLeScanner != null) {
                try {
                    mBluetoothLeScanner.stopScan(mScanCallback);
                    Log.d(TAG, "BLE scan stopped");
                } catch (Exception e) {
                    Log.e(TAG, "Error stopping scan: " + e.getMessage());
                }
            }
        }
    }

    // Modern Device scan callback (API 21+)
    @SuppressLint("MissingPermission")
    private ScanCallback mScanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            super.onScanResult(callbackType, result);

            if (result == null) {
                Log.w(TAG, "Null scan result");
                return;
            }

            final BluetoothDevice device = result.getDevice();
            final int rssi = result.getRssi();

            if (device == null) {
                Log.w(TAG, "Null device in scan result");
                return;
            }

            Log.d(TAG, "Device found: " + (device.getName() != null ? device.getName() : "Unknown")
                    + " (" + device.getAddress() + ") RSSI: " + rssi);

            // Apply RSSI filter (rssi is negative, so we check if it's stronger than threshold)
            if (rssi > signalStrength) {
                mHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        ma.addDevice(device, rssi);
                    }
                });
            }
        }

        @Override
        public void onBatchScanResults(List<ScanResult> results) {
            super.onBatchScanResults(results);
            Log.d(TAG, "Batch scan results: " + results.size() + " devices");
            for (ScanResult result : results) {
                onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, result);
            }
        }

        @Override
        public void onScanFailed(int errorCode) {
            Log.e(TAG, "Scan failed with error code: " + errorCode);
            Utils.toast(ma.getApplicationContext(), "BLE Scan failed: " + errorCode);

            // Error codes:
            // 1 = SCAN_FAILED_ALREADY_STARTED
            // 2 = SCAN_FAILED_APPLICATION_REGISTRATION_FAILED
            // 3 = SCAN_FAILED_INTERNAL_ERROR
            // 4 = SCAN_FAILED_FEATURE_UNSUPPORTED
            // 5 = SCAN_FAILED_OUT_OF_HARDWARE_RESOURCES
        }
    };
}