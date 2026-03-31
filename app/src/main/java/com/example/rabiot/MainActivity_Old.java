package com.example.rabiot;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.util.Log;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.annotation.RequiresPermission;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.video.FileOutputOptions;
import androidx.camera.video.Quality;
import androidx.camera.video.QualitySelector;
import androidx.camera.video.Recorder;
import androidx.camera.video.Recording;
import androidx.camera.video.VideoCapture;
import androidx.camera.view.PreviewView;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.common.util.concurrent.ListenableFuture;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutionException;

public class MainActivity_Old extends AppCompatActivity {
    private static final String TAG = "RabiotMain";
    private static final int REQUEST_ENABLE_BT = 1;
    private static final int REQUEST_PERMISSIONS = 2;

    private BluetoothAdapter bluetoothAdapter;
    private BluetoothLeScanner bluetoothLeScanner;
    private BluetoothGatt bluetoothGatt;
    private BluetoothGattCharacteristic notifyCharacteristic;

    private TextView dataTextView;
    private Button scanButton;
    private Button recordButton;
    private ListView deviceListView;
    private PreviewView cameraPreview;

    private boolean isRecording = false;
    private FileWriter csvWriter;
    private long recordingStartTime;
    private String currentTimestamp;
    private File recordingDir;

    private VideoCapture<Recorder> videoCapture;
    private Recording currentRecording;
    private ProcessCameraProvider cameraProvider;

    private ArrayAdapter<String> deviceListAdapter;
    private final ArrayList<BluetoothDevice> scannedDevices = new ArrayList<>();

    private final UUID SERVICE_UUID = UUID.fromString("4fafc201-1fb5-459e-8fcc-c5c9c331914b");

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_main_old);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            v.setPadding(
                    insets.getInsets(WindowInsetsCompat.Type.systemBars()).left,
                    insets.getInsets(WindowInsetsCompat.Type.systemBars()).top,
                    insets.getInsets(WindowInsetsCompat.Type.systemBars()).right,
                    insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
            );
            return insets;
        });

        dataTextView = findViewById(R.id.text_data);
        scanButton = findViewById(R.id.button_scan);
        recordButton = findViewById(R.id.button_record);
        deviceListView = findViewById(R.id.device_list);
        cameraPreview = findViewById(R.id.camera_preview);

        BluetoothManager bluetoothManager = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        bluetoothAdapter = bluetoothManager.getAdapter();

        deviceListAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1);
        deviceListView.setAdapter(deviceListAdapter);

        scanButton.setOnClickListener(v -> startScan());
        recordButton.setOnClickListener(v -> toggleRecording());
        deviceListView.setOnItemClickListener((parent, view, position, id) -> {
            BluetoothDevice device = scannedDevices.get(position);
            connectToDevice(device);
        });

        createRecordingDirectory();
        requestPermissionsIfNeeded();
        startCameraPreview();
    }

    private void createRecordingDirectory() {
        recordingDir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Rabiot_Recordings");
        if (!recordingDir.exists()) {
            if (recordingDir.mkdirs()) {
                Log.d(TAG, "Recording directory created: " + recordingDir.getAbsolutePath());
            } else {
                Log.e(TAG, "Failed to create recording directory");
            }
        }
    }

    private void requestPermissionsIfNeeded() {
        ArrayList<String> permissions = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions.add(Manifest.permission.BLUETOOTH_SCAN);
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT);
        } else {
            permissions.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        permissions.add(Manifest.permission.CAMERA);
        permissions.add(Manifest.permission.RECORD_AUDIO);
        permissions.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        permissions.add(Manifest.permission.READ_EXTERNAL_STORAGE);

        ArrayList<String> missingPermissions = new ArrayList<>();
        for (String permission : permissions) {
            if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED) {
                missingPermissions.add(permission);
            }
        }

        if (!missingPermissions.isEmpty()) {
            ActivityCompat.requestPermissions(this, missingPermissions.toArray(new String[0]), REQUEST_PERMISSIONS);
        }
    }

    private void startScan() {
        if (bluetoothAdapter == null) {
            Toast.makeText(this, "Bluetooth not supported", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!bluetoothAdapter.isEnabled()) {
            Intent enableBtIntent = new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE);
            startActivityForResult(enableBtIntent, REQUEST_ENABLE_BT);
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Bluetooth scan permission required", Toast.LENGTH_SHORT).show();
                return;
            }
        }

        bluetoothLeScanner = bluetoothAdapter.getBluetoothLeScanner();
        if (bluetoothLeScanner == null) {
            Toast.makeText(this, "Bluetooth LE scanner not available", Toast.LENGTH_SHORT).show();
            return;
        }

        scannedDevices.clear();
        deviceListAdapter.clear();
        Toast.makeText(this, "Scanning for BLE devices (10 seconds)...", Toast.LENGTH_SHORT).show();
        Log.d(TAG, "Starting BLE scan");

        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        bluetoothLeScanner.startScan(scanCallback);

        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            if (bluetoothLeScanner != null) {
                try {
                    if (ActivityCompat.checkSelfPermission(MainActivity_Old.this, Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                        return;
                    }
                    bluetoothLeScanner.stopScan(scanCallback);
                    Log.d(TAG, "BLE scan stopped. Found " + scannedDevices.size() + " devices");
                    if (scannedDevices.size() == 0) {
                        Toast.makeText(MainActivity_Old.this, "No BLE devices found", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(MainActivity_Old.this, "Found " + scannedDevices.size() + " devices", Toast.LENGTH_SHORT).show();
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Error stopping scan", e);
                }
            }
        }, 10000);
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            BluetoothDevice device = result.getDevice();
            if (device.getName() != null && !scannedDevices.contains(device)) {
                scannedDevices.add(device);
                Log.d(TAG, "Found device: " + device.getName() + " (" + device.getAddress() + ")");
                runOnUiThread(() -> {
                    deviceListAdapter.add(device.getName() + "\n" + device.getAddress());
                    deviceListAdapter.notifyDataSetChanged();
                });
            }
        }
    };

    private void connectToDevice(BluetoothDevice device) {
        if (bluetoothLeScanner != null) {
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                return;
            }
            bluetoothLeScanner.stopScan(scanCallback);
        }

        Toast.makeText(this, "Connecting to " + device.getName(), Toast.LENGTH_SHORT).show();
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Bluetooth connect permission required", Toast.LENGTH_SHORT).show();
            return;
        }
        device.connectGatt(MainActivity_Old.this, false, gattCallback);
    }

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
        @Override
        public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                Log.i(TAG, "Connected to GATT server");
                gatt.discoverServices();
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                Log.i(TAG, "Disconnected");
                runOnUiThread(() -> dataTextView.setText("Disconnected"));
            }
        }

        @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
        @Override
        public void onServicesDiscovered(BluetoothGatt gatt, int status) {
            BluetoothGattService service = gatt.getService(SERVICE_UUID);
            if (service != null && !service.getCharacteristics().isEmpty()) {
                notifyCharacteristic = service.getCharacteristics().get(0);
                gatt.setCharacteristicNotification(notifyCharacteristic, true);
                bluetoothGatt = gatt;
                runOnUiThread(() -> Toast.makeText(MainActivity_Old.this, "Connected & Subscribed", Toast.LENGTH_SHORT).show());
            }
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic) {
            byte[] data = characteristic.getValue();
            String value = new String(data, StandardCharsets.UTF_8).trim();
            runOnUiThread(() -> dataTextView.setText("Value: " + value));
            if (isRecording) {
                saveData(value);
            }
        }
    };

    private void toggleRecording() {
        if (isRecording) {
            stopRecording();
        } else {
            startRecording();
        }
    }

    private void startRecording() {
        try {
            currentTimestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());

            // Create video file
            File videoFile = new File(recordingDir, "video_" + currentTimestamp + ".mp4");
            Log.d(TAG, "Video file path: " + videoFile.getAbsolutePath());

            // Start video recording
            if (videoCapture != null) {
                FileOutputOptions outputOptions = new FileOutputOptions.Builder(videoFile).build();
                if (ActivityCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    Toast.makeText(this, "Audio permission required", Toast.LENGTH_SHORT).show();
                    return;
                }
                currentRecording = videoCapture.getOutput()
                        .prepareRecording(this, outputOptions)
                        .withAudioEnabled()
                        .start(ContextCompat.getMainExecutor(this), recordEvent -> {
                            Log.d(TAG, "Video event: " + recordEvent.getClass().getSimpleName());
                        });
                Log.d(TAG, "Video recording started");
            } else {
                Log.e(TAG, "VideoCapture is null!");
                Toast.makeText(this, "Camera not ready", Toast.LENGTH_SHORT).show();
                return;
            }

            // ✅ Start CSV data logging (UPDATED FILE NAME)
            File csvFile = new File(recordingDir, "Log_" + currentTimestamp + ".csv");
            csvWriter = new FileWriter(csvFile, false);
            csvWriter.write("Timestamp_ms,Value\n");
            csvWriter.flush();

            recordingStartTime = System.currentTimeMillis();
            isRecording = true;
            recordButton.setText("Stop Recording");

            String message = "Recording started\nPath: " + recordingDir.getAbsolutePath();
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
            Log.d(TAG, message);
        } catch (IOException e) {
            Log.e(TAG, "Error starting recording", e);
            Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void saveData(String value) {
        if (csvWriter != null && isRecording) {
            try {
                long time = System.currentTimeMillis() - recordingStartTime;
                csvWriter.write(time + "," + value + "\n");
                csvWriter.flush();
            } catch (IOException e) {
                Log.e(TAG, "Error saving data", e);
            }
        }
    }

    private void stopRecording() {
        isRecording = false;
        recordButton.setText("Start Recording");

        // Stop video recording
        if (currentRecording != null) {
            try {
                currentRecording.stop();
                currentRecording = null;
                Log.d(TAG, "Video recording stopped");
            } catch (Exception e) {
                Log.e(TAG, "Error stopping video", e);
            }
        }

        // Stop CSV logging
        try {
            if (csvWriter != null) {
                csvWriter.close();
                csvWriter = null;
                Log.d(TAG, "CSV logging stopped");
            }
            Toast.makeText(this, "Recording stopped\nFiles saved to:\n" + recordingDir.getAbsolutePath(), Toast.LENGTH_LONG).show();
        } catch (IOException e) {
            Log.e(TAG, "Error stopping recording", e);
        }
    }

    private void startCameraPreview() {
        ListenableFuture<ProcessCameraProvider> cameraProviderFuture = ProcessCameraProvider.getInstance(this);
        cameraProviderFuture.addListener(() -> {
            try {
                cameraProvider = cameraProviderFuture.get();
                Preview preview = new Preview.Builder().build();
                preview.setSurfaceProvider(cameraPreview.getSurfaceProvider());

                Recorder recorder = new Recorder.Builder()
                        .setQualitySelector(QualitySelector.from(Quality.HIGHEST))
                        .build();
                videoCapture = VideoCapture.withOutput(recorder);

                CameraSelector cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA;
                cameraProvider.unbindAll();
                cameraProvider.bindToLifecycle(this, cameraSelector, preview, videoCapture);

                Log.d(TAG, "Camera setup successful");
            } catch (ExecutionException | InterruptedException e) {
                Log.e(TAG, "Error starting camera", e);
                Toast.makeText(MainActivity_Old.this, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        }, ContextCompat.getMainExecutor(this));
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (bluetoothGatt != null) {
            bluetoothGatt.close();
        }
        if (currentRecording != null) {
            try {
                currentRecording.stop();
            } catch (Exception e) {
                Log.e(TAG, "Error in onDestroy", e);
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_PERMISSIONS) {
            boolean allGranted = true;
            for (int result : grantResults) {
                if (result != PackageManager.PERMISSION_GRANTED) {
                    allGranted = false;
                    break;
                }
            }
            if (allGranted) {
                Log.d(TAG, "All permissions granted");
                startCameraPreview();
            } else {
                Toast.makeText(this, "Some permissions were denied", Toast.LENGTH_SHORT).show();
            }
        }
    }
}
