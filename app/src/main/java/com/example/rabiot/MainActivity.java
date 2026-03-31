package com.example.rabiot;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import androidx.camera.core.CameraSelector;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.video.FileOutputOptions;
import androidx.camera.video.Quality;
import androidx.camera.video.QualitySelector;
import androidx.camera.video.Recorder;
import androidx.camera.video.Recording;
import androidx.camera.video.VideoCapture;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.database.ValueEventListener;
import com.google.firebase.storage.FirebaseStorage;
import com.google.firebase.storage.StorageReference;

import org.json.JSONObject;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.BufferedReader;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutionException;

public class MainActivity extends AppCompatActivity implements View.OnClickListener, AdapterView.OnItemClickListener {
    private final static String TAG = MainActivity.class.getSimpleName();

    public static final int REQUEST_ENABLE_BT = 1;
    private static final int REQUEST_PERMISSIONS = 2;
    private static final int QR_SCAN_REQUEST = 3; // NEW: QR Scanner request code

    private final UUID SERVICE_UUID = UUID.fromString("4fafc201-1fb5-459e-8fcc-c5c9c331914b");
    private final UUID WEIGHT_CHARACTERISTIC_UUID = UUID.fromString("beb5483e-36e1-4688-b7f5-ea07361b26a8");
    private final UUID SPEED_CHARACTERISTIC_UUID = UUID.fromString("beb5483e-36e1-4688-b7f5-ea07361b26a9");

    private HashMap<String, BTLE_Device> mBTDevicesHashMap;
    private ArrayList<BTLE_Device> mBTDevicesArrayList;
    private ListAdapter_BTLE_Devices adapter;

    private Button btn_Scan;
    private Button btn_Record;
    private Button btn_ScanQR; // NEW: QR Scanner button
    private TextView dataTextView;
    private TextView weightLeftTextView;
    private TextView weightRightTextView;
    private TextView speedTextView;

    // Equilibrium bar components
    private View balanceIndicator;
    private View balanceFillLeft;
    private View balanceFillRight;

    // Upload progress UI
    private LinearLayout uploadProgressContainer;
    private ProgressBar uploadProgressBar;
    private TextView uploadProgressText;

    private BroadcastReceiver_BTState mBTStateUpdateReceiver;
    private Scanner_BTLE mBTLeScanner;
    private BluetoothGatt bluetoothGatt;
    private BluetoothGattCharacteristic weightCharacteristic;
    private BluetoothGattCharacteristic speedCharacteristic;

    // Recording fields
    private boolean isRecording = false;
    private FileWriter dataCsvWriter;
    private File recordingDir;
    private VideoCapture<Recorder> videoCapture;
    private Recording currentRecording;
    private ProcessCameraProvider cameraProvider;
    private String currentSessionTimestamp;

    // Current sensor values
    private long currentWeightRaw = 0;
    private float currentSpeed = 0.0f;

    // Firebase references
    private StorageReference storageReference;
    private DatabaseReference databaseReference;
    private boolean firebaseInitialized = false;

    // Authentication
    private String authenticatedUserId = null;
    private File loginJsonFile;

    // Upload Queue Manager
    private UploadQueueManager uploadQueueManager;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        if (!getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) {
            Utils.toast(getApplicationContext(), "BLE not supported");
            finish();
        }

        // Initialize Firebase Storage and Database
        storageReference = FirebaseStorage.getInstance().getReference();
        databaseReference = FirebaseDatabase.getInstance().getReference();

        try {
            firebaseInitialized = true;
            Log.d(TAG, "Firebase initialized successfully");
        } catch (Exception e) {
            Log.e(TAG, "Error initializing Firebase", e);
            Utils.toast(this, "Firebase initialization failed: " + e.getMessage());
            firebaseInitialized = false;
        }

        // Initialize Upload Queue Manager
        uploadQueueManager = new UploadQueueManager(this, storageReference, this);

        // Initialize UI components
        btn_Scan = findViewById(R.id.button_scan);
        btn_Record = findViewById(R.id.button_record);
        btn_ScanQR = findViewById(R.id.button_scan_qr); // NEW: Initialize QR scanner button
        ListView listView = findViewById(R.id.device_list);
        dataTextView = findViewById(R.id.text_data);
        weightLeftTextView = findViewById(R.id.text_weight_left);
        weightRightTextView = findViewById(R.id.text_weight_right);
        speedTextView = findViewById(R.id.text_speed);

        // Initialize equilibrium bar components
        balanceIndicator = findViewById(R.id.balance_indicator);
        balanceFillLeft = findViewById(R.id.balance_fill_left);
        balanceFillRight = findViewById(R.id.balance_fill_right);

        // Setup listeners
        btn_Scan.setOnClickListener(this);
        btn_Record.setOnClickListener(v -> toggleRecording());
        btn_ScanQR.setOnClickListener(v -> openQRScanner()); // NEW: QR scanner button listener
        listView.setOnItemClickListener(this);

        mBTStateUpdateReceiver = new BroadcastReceiver_BTState(getApplicationContext());
        mBTLeScanner = new Scanner_BTLE(this, 7500, -90);

        mBTDevicesHashMap = new HashMap<>();
        mBTDevicesArrayList = new ArrayList<>();
        adapter = new ListAdapter_BTLE_Devices(this, R.layout.btle_device_list_item, mBTDevicesArrayList);
        listView.setAdapter(adapter);

        // Setup upload progress bar
        setupUploadProgressBar();

        // Camera and Permissions setup
        createRecordingDirectory();
        requestPermissionsIfNeeded();

        // Register network connectivity callback
        registerNetworkCallback();
    }

    /**
     * NEW: Open QR Scanner Activity
     */
    private void openQRScanner() {
        Intent intent = new Intent(MainActivity.this, QRScannerActivity.class);
        startActivityForResult(intent, QR_SCAN_REQUEST);
    }

    /**
     * Update the equilibrium bar based on weight difference
     * @param weightDifference Positive = right side heavier, Negative = left side heavier
     */
    private void updateEquilibriumBar(long weightDifference) {
        if (balanceIndicator == null) return;

        // Get the parent container width
        balanceIndicator.post(() -> {
            View parent = (View) balanceIndicator.getParent();
            int parentWidth = parent.getWidth();
            int indicatorWidth = balanceIndicator.getWidth();

            // Maximum displacement (half the parent width minus indicator width)
            int maxDisplacement = (parentWidth / 2) - (indicatorWidth / 2);

            // Define weight threshold for maximum displacement (e.g., 1000g = full displacement)
            float weightThreshold = 1000f;

            // Calculate displacement ratio (-1 to 1)
            float ratio = Math.max(-1f, Math.min(1f, weightDifference / weightThreshold));

            // Calculate actual displacement in pixels
            int displacement = (int) (ratio * maxDisplacement);

            // Animate the indicator
            balanceIndicator.animate()
                    .translationX(displacement)
                    .setDuration(200)
                    .setInterpolator(new AccelerateDecelerateInterpolator())
                    .start();

            // Update fill bars
            if (weightDifference < 0) {
                // Left side heavier
                int fillWidth = Math.abs(displacement);
                balanceFillLeft.setVisibility(View.VISIBLE);
                balanceFillRight.setVisibility(View.INVISIBLE);

                FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) balanceFillLeft.getLayoutParams();
                params.width = fillWidth;
                params.gravity = Gravity.CENTER_VERTICAL | Gravity.START;
                balanceFillLeft.setLayoutParams(params);

            } else if (weightDifference > 0) {
                // Right side heavier
                int fillWidth = Math.abs(displacement);
                balanceFillLeft.setVisibility(View.INVISIBLE);
                balanceFillRight.setVisibility(View.VISIBLE);

                FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) balanceFillRight.getLayoutParams();
                params.width = fillWidth;
                params.gravity = Gravity.CENTER_VERTICAL | Gravity.END;
                balanceFillRight.setLayoutParams(params);

            } else {
                // Balanced
                balanceFillLeft.setVisibility(View.INVISIBLE);
                balanceFillRight.setVisibility(View.INVISIBLE);
            }
        });
    }

    /**
     * Authenticate user by reading login.json and checking against Firebase Database
     * Firebase structure: User -> { Password, email, userId }
     */
    /**
     * Refined authentication logic to read from the 'Rabiot' folder in Downloads
     */
    private void authenticateUser() {
        // 1. Change path to the 'Rabiot' folder in public Downloads (where you likely put the file)
        File rabiotDir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Rabiot");
        loginJsonFile = new File(rabiotDir, "login.json");

        Log.d(TAG, "Looking for login.json at: " + loginJsonFile.getAbsolutePath());

        if (!loginJsonFile.exists()) {
            Log.e(TAG, "login.json not found! Creating folder and sample...");
            if (!rabiotDir.exists()) rabiotDir.mkdirs();
            createSampleLoginFile(); // This will create it in the right place now
            return;
        }

        try {
            BufferedReader reader = new BufferedReader(new FileReader(loginJsonFile));
            StringBuilder jsonBuilder = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                jsonBuilder.append(line);
            }
            reader.close();

            JSONObject loginData = new JSONObject(jsonBuilder.toString());
            // Use optString to avoid crashes if keys are missing
            String email = loginData.optString("email");
            String password = loginData.optString("password");

            if (!email.isEmpty() && !password.isEmpty()) {
                checkFirebaseCredentials(email, password);
            } else {
                Utils.toast(this, "login.json is empty or invalid format");
            }

        } catch (Exception e) {
            Log.e(TAG, "Error reading login.json", e);
        }
    }

    /**
     * Matches your specific Firebase structure: /User/{email, Password, userId}
     */
    private void checkFirebaseCredentials(String email, String password) {
        if (databaseReference == null) return;

        // We point to the "User" node
        databaseReference.child("User").addListenerForSingleValueEvent(new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                if (snapshot.exists()) {
                    // Note: Firebase keys are case-sensitive.
                    // Based on your info: email (lowercase), Password (Upper P), userId (camelCase)
                    String dbEmail = snapshot.child("email").getValue(String.class);
                    String dbPassword = snapshot.child("Password").getValue(String.class);
                    String dbUserId = snapshot.child("userId").getValue(String.class);

                    if (email.equalsIgnoreCase(dbEmail) && password.equals(dbPassword)) {
                        authenticatedUserId = dbUserId;
                        Utils.toast(MainActivity.this, "Glasses Auth Success: " + dbUserId);
                        Log.d(TAG, "Authenticated successfully as " + dbUserId);
                    } else {
                        Utils.toast(MainActivity.this, "Auth Failed: Credentials mismatch");
                    }
                } else {
                    Log.e(TAG, "Node 'User' does not exist in Database");
                }
            }

            @Override
            public void onCancelled(@NonNull DatabaseError error) {
                Log.e(TAG, "Firebase Error: " + error.getMessage());
            }
        });
    }
    /**
     * Create sample login.json file
     */
    private void createSampleLoginFile() {
        try {
            FileWriter writer = new FileWriter(loginJsonFile);
            writer.write("{\n");
            writer.write("  \"email\": \"ergi2719@gmail.com\",\n");
            writer.write("  \"password\": \"Ergi\"\n");
            writer.write("}\n");
            writer.close();

            Log.d(TAG, "Sample login.json created at: " + loginJsonFile.getAbsolutePath());
            Utils.toast(this, "login.json created! Location:\n" + loginJsonFile.getAbsolutePath());

            // Automatically try to authenticate after creating the file
            new android.os.Handler().postDelayed(() -> {
                Log.d(TAG, "Auto-authenticating after file creation...");
                authenticateUser();
            }, 1000);

        } catch (IOException e) {
            Log.e(TAG, "Error creating login.json", e);
            Utils.toast(this, "Error creating login file");
        }
    }

    private void setupUploadProgressBar() {
        LinearLayout rootLayout = findViewById(R.id.main_layout);

        uploadProgressContainer = new LinearLayout(this);
        uploadProgressContainer.setOrientation(LinearLayout.HORIZONTAL);
        uploadProgressContainer.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dpToPx(40)
        ));
        uploadProgressContainer.setBackgroundColor(0xFFF5F5F5);
        uploadProgressContainer.setPadding(dpToPx(8), dpToPx(4), dpToPx(8), dpToPx(4));
        uploadProgressContainer.setVisibility(View.GONE);

        uploadProgressText = new TextView(this);
        uploadProgressText.setLayoutParams(new LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.MATCH_PARENT,
                0.3f
        ));
        uploadProgressText.setText("Uploading...");
        uploadProgressText.setTextSize(12);
        uploadProgressText.setGravity(Gravity.CENTER_VERTICAL);
        uploadProgressText.setPadding(dpToPx(4), 0, dpToPx(8), 0);
        uploadProgressText.setTextColor(0xFF333333);

        uploadProgressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        uploadProgressBar.setLayoutParams(new LinearLayout.LayoutParams(
                0,
                dpToPx(16),
                0.7f
        ));
        uploadProgressBar.setMax(100);
        uploadProgressBar.setProgress(0);

        uploadProgressContainer.addView(uploadProgressText);
        uploadProgressContainer.addView(uploadProgressBar);

        rootLayout.addView(uploadProgressContainer, 0);
    }

    private int dpToPx(int dp) {
        return (int) (dp * getResources().getDisplayMetrics().density);
    }

    public void showUploadProgress(int progress, String fileName) {
        runOnUiThread(() -> {
            uploadProgressContainer.setVisibility(View.VISIBLE);
            uploadProgressBar.setProgress(progress);
            uploadProgressText.setText("Uploading: " + progress + "%");
        });
    }

    public void hideUploadProgress() {
        runOnUiThread(() -> {
            uploadProgressContainer.setVisibility(View.GONE);
            uploadProgressBar.setProgress(0);
            uploadProgressText.setText("Uploading...");
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        registerReceiver(mBTStateUpdateReceiver, new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED));
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopScan();
    }

    @Override
    protected void onStop() {
        super.onStop();
        unregisterReceiver(mBTStateUpdateReceiver);
        stopScan();
    }

    @SuppressLint("MissingPermission")
    @Override
    public void onDestroy() {
        super.onDestroy();
        if (bluetoothGatt != null) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
                bluetoothGatt.close();
            }
            bluetoothGatt = null;
        }
        if (currentRecording != null) {
            try {
                currentRecording.stop();
            } catch (Exception e) {
                Log.e(TAG, "Error stopping video in onDestroy", e);
            }
        }
        try {
            if (dataCsvWriter != null) {
                dataCsvWriter.close();
            }
        } catch (IOException e) {
            Log.e(TAG, "Error closing csvWriter in onDestroy", e);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == REQUEST_ENABLE_BT) {
            if (resultCode == RESULT_CANCELED) {
                Utils.toast(getApplicationContext(), "Please turn on Bluetooth");
            }
        }
        // NEW: Handle QR Scanner result
        else if (requestCode == QR_SCAN_REQUEST && resultCode == RESULT_OK) {
            // QR code was scanned successfully and login.json was updated
            Utils.toast(this, "QR scanned! Authenticating...");

            // Trigger authentication with new credentials
            new android.os.Handler().postDelayed(() -> {
                authenticateUser();
            }, 500);
        }
    }

    @Override
    public void onClick(View v) {
        if (v.getId() == R.id.button_scan) {
            Utils.toast(getApplicationContext(), "Scan Button Pressed");
            if (!mBTLeScanner.isScanning()) {
                startScan();
            } else {
                stopScan();
            }
        }
    }

    @SuppressLint("MissingPermission")
    @Override
    public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
        BluetoothDevice device = mBTDevicesArrayList.get(position).getBluetoothDevice();
        connectToDevice(device);
    }

    public void addDevice(BluetoothDevice device, int rssi) {
        String address = device.getAddress();
        if (!mBTDevicesHashMap.containsKey(address)) {
            BTLE_Device btleDevice = new BTLE_Device(device);
            btleDevice.setRSSI(rssi);
            mBTDevicesHashMap.put(address, btleDevice);
            mBTDevicesArrayList.add(btleDevice);
        } else {
            Objects.requireNonNull(mBTDevicesHashMap.get(address)).setRSSI(rssi);
        }
        adapter.notifyDataSetChanged();
    }

    public void startScan() {
        btn_Scan.setText("Scanning...");
        mBTDevicesArrayList.clear();
        mBTDevicesHashMap.clear();
        adapter.notifyDataSetChanged();
        mBTLeScanner.start();
    }

    public void stopScan() {
        btn_Scan.setText("Start Scan");
        mBTLeScanner.stop();
    }

    @SuppressLint("MissingPermission")
    private void connectToDevice(BluetoothDevice device) {
        if (mBTLeScanner.isScanning()) {
            mBTLeScanner.stop();
        }
        Utils.toast(this, "Connecting to " + device.getName());
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "BLUETOOTH_CONNECT permission missing for connectGatt");
            return;
        }
        device.connectGatt(MainActivity.this, false, gattCallback);
    }

    @SuppressLint("MissingPermission")
    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                Log.i(TAG, "Connected to GATT server");
                if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) { return; }
                gatt.discoverServices();
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                Log.i(TAG, "Disconnected");
                runOnUiThread(() -> {
                    dataTextView.setText("Disconnected");
                    weightLeftTextView.setText("--");
                    weightRightTextView.setText("--");
                    speedTextView.setText("--");
                    updateEquilibriumBar(0); // Reset bar to center
                });
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt gatt, int status) {
            BluetoothGattService service = gatt.getService(SERVICE_UUID);
            if (service != null) {
                weightCharacteristic = service.getCharacteristic(WEIGHT_CHARACTERISTIC_UUID);
                if (weightCharacteristic != null) {
                    if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) { return; }
                    gatt.setCharacteristicNotification(weightCharacteristic, true);
                    Log.i(TAG, "Weight characteristic notifications enabled");
                }

                speedCharacteristic = service.getCharacteristic(SPEED_CHARACTERISTIC_UUID);
                if (speedCharacteristic != null) {
                    if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) { return; }
                    gatt.setCharacteristicNotification(speedCharacteristic, true);
                    Log.i(TAG, "Speed characteristic notifications enabled");
                }

                bluetoothGatt = gatt;
                runOnUiThread(() -> Utils.toast(MainActivity.this, "Connected to ESP32"));
            }
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic) {
            byte[] data = characteristic.getValue();

            if (characteristic.getUuid().equals(WEIGHT_CHARACTERISTIC_UUID)) {
                if (data != null && data.length >= 4) {
                    int weightValue = ((data[3] & 0xFF) << 24) |
                            ((data[2] & 0xFF) << 16) |
                            ((data[1] & 0xFF) << 8) |
                            (data[0] & 0xFF);

                    currentWeightRaw = weightValue;
                    Log.d(TAG, "Weight received (raw): " + weightValue);

                    runOnUiThread(() -> {
                        updateWeightDisplay(weightValue);
                        updateEquilibriumBar(weightValue);
                    });

                    if (isRecording) {
                        saveSensorData();
                    }
                }
            }
            else if (characteristic.getUuid().equals(SPEED_CHARACTERISTIC_UUID)) {
                if (data != null && data.length >= 4) {
                    long speedValueRaw = ((data[3] & 0xFFL) << 24) |
                            ((data[2] & 0xFFL) << 16) |
                            ((data[1] & 0xFFL) << 8) |
                            (data[0] & 0xFFL);

                    float speedValue = speedValueRaw / 100.0f;
                    currentSpeed = speedValue;
                    Log.d(TAG, "Speed received: " + speedValue + " km/h");

                    runOnUiThread(() -> {
                        speedTextView.setText(String.format(Locale.US, "%.1f", speedValue));
                    });

                    if (isRecording) {
                        saveSensorData();
                    }
                }
            }
        }
    };

    private void updateWeightDisplay(long weightValue) {
        long absoluteWeight = Math.abs(weightValue);

        if (weightValue < 0) {
            weightLeftTextView.setText(String.valueOf(absoluteWeight) + "g");
            weightRightTextView.setText("--");
        } else {
            weightLeftTextView.setText("--");
            weightRightTextView.setText(String.valueOf(absoluteWeight) + "g");
        }

        dataTextView.setText(String.format(Locale.US, "Weight Diff: %d g | Speed: %.1f km/h",
                weightValue, currentSpeed));
    }

    private void toggleRecording() {
        if (isRecording) {
            stopRecording();
        } else {
            startRecording();
        }
    }

    @SuppressLint("MissingPermission")
    private void startRecording() {
        // Check if user is authenticated
        if (authenticatedUserId == null) {
            Log.e(TAG, "Not authenticated - attempting login");
            Utils.toast(this, "Not authenticated. Trying to login...");
            authenticateUser();
            return;
        }

        // Check if camera is ready
        if (videoCapture == null) {
            Log.e(TAG, "Camera not initialized");
            Utils.toast(this, "Camera not ready. Please grant all permissions and restart the app.");
            return;
        }

        try {
            currentSessionTimestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());

            // Create video file
            File videoFile = new File(recordingDir, "video_" + currentSessionTimestamp + ".mp4");

            FileOutputOptions outputOptions = new FileOutputOptions.Builder(videoFile).build();

            // Start video recording
            currentRecording = videoCapture.getOutput()
                    .prepareRecording(this, outputOptions)
                    .withAudioEnabled()
                    .start(ContextCompat.getMainExecutor(this), recordEvent -> {
                        // Video recording events can be handled here if needed
                    });

            Log.d(TAG, "Video recording started: " + videoFile.getAbsolutePath());

            // Create CSV file
            File dataCsvFile = new File(recordingDir, "Data_Log_" + currentSessionTimestamp + ".csv");
            dataCsvWriter = new FileWriter(dataCsvFile, false);
            dataCsvWriter.write("Timestamp,Weight_g,Speed_kmh\n");

            String startTimestamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
            dataCsvWriter.write(startTimestamp + ",START,START\n");
            dataCsvWriter.flush();

            isRecording = true;
            btn_Record.setText("Stop Recording");
            Utils.toast(this, "Recording started (Video + CSV)");
            Log.d(TAG, "Recording started at " + startTimestamp);
        } catch (IOException e) {
            Log.e(TAG, "Error starting recording", e);
            Utils.toast(this, "Error: " + e.getMessage());
        }
    }

    private void saveSensorData() {
        if (dataCsvWriter != null && isRecording) {
            try {
                String currentTimestamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
                dataCsvWriter.write(String.format(Locale.US, "%s,%d,%.2f\n",
                        currentTimestamp, currentWeightRaw, currentSpeed));
                dataCsvWriter.flush();
            } catch (IOException e) {
                Log.e(TAG, "Error saving sensor data", e);
            }
        }
    }

    private void stopRecording() {
        isRecording = false;
        btn_Record.setText("Start Recording");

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

        // Close CSV writer
        try {
            if (dataCsvWriter != null) {
                dataCsvWriter.close();
                dataCsvWriter = null;
            }
            Log.d(TAG, "CSV writer closed");

            Utils.toast(this, "Recording stopped - Queuing upload...");
            queueFilesForUpload();

        } catch (IOException e) {
            Log.e(TAG, "Error stopping recording", e);
        }
    }

    private void queueFilesForUpload() {
        if (!firebaseInitialized) {
            Log.e(TAG, "Firebase not initialized");
            return;
        }

        if (authenticatedUserId == null) {
            Log.e(TAG, "User not authenticated - saving locally only");
            Utils.toast(this, "Files saved locally (not authenticated)");
            return;
        }

        if (currentSessionTimestamp == null) {
            Log.e(TAG, "Session timestamp is null");
            return;
        }

        try {
            // Upload path: userId/Rabiot_Recordings/timestamp/files
            String basePath = authenticatedUserId + "/Rabiot_Recordings/" + currentSessionTimestamp;

            // Queue CSV file
            File csvFile = new File(recordingDir, "Data_Log_" + currentSessionTimestamp + ".csv");
            if (csvFile.exists()) {
                String csvStoragePath = basePath + "/Data_Log_" + currentSessionTimestamp + ".csv";

                uploadQueueManager.queueFileUpload(csvFile, csvStoragePath, "csv",
                        new UploadQueueManager.UploadCallback() {
                            @Override
                            public void onSuccess(String fileName) {
                                Log.d(TAG, "CSV uploaded: " + fileName);
                            }

                            @Override
                            public void onFailure(String fileName, Exception exception) {
                                Log.e(TAG, "CSV upload failed: " + fileName, exception);
                            }
                        });

                Log.d(TAG, "CSV queued: " + csvStoragePath);
            }

            // Queue video file
            File videoFile = new File(recordingDir, "video_" + currentSessionTimestamp + ".mp4");
            if (videoFile.exists()) {
                String videoStoragePath = basePath + "/video_" + currentSessionTimestamp + ".mp4";

                uploadQueueManager.queueFileUpload(videoFile, videoStoragePath, "video",
                        new UploadQueueManager.UploadCallback() {
                            @Override
                            public void onSuccess(String fileName) {
                                Log.d(TAG, "Video uploaded: " + fileName);
                            }

                            @Override
                            public void onFailure(String fileName, Exception exception) {
                                Log.e(TAG, "Video upload failed: " + fileName, exception);
                            }
                        });

                Log.d(TAG, "Video queued: " + videoStoragePath);
            }

        } catch (Exception e) {
            Log.e(TAG, "Error queuing files", e);
        }
    }

    public void retryPendingUploads() {
        if (uploadQueueManager.getQueueSize() > 0) {
            Log.d(TAG, "Retrying pending uploads");
            uploadQueueManager.processQueue();
        }
    }

    private void registerNetworkCallback() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            ConnectivityManager connectivityManager =
                    (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);

            if (connectivityManager != null) {
                connectivityManager.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
                    @Override
                    public void onAvailable(@NonNull android.net.Network network) {
                        super.onAvailable(network);
                        Log.d(TAG, "Network available - retrying uploads");
                        if (uploadQueueManager != null) {
                            uploadQueueManager.processQueue();
                        }
                    }
                });
            }
        }
    }

    private void createRecordingDirectory() {
        recordingDir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Rabiot_Recordings");
        if (!recordingDir.exists()) {
            recordingDir.mkdirs();
        }
        Log.d(TAG, "Recording directory: " + recordingDir.getAbsolutePath());
    }

    private void requestPermissionsIfNeeded() {
        ArrayList<String> permissionsToRequest = new ArrayList<>();

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN)
                    != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.BLUETOOTH_SCAN);
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
                    != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.BLUETOOTH_CONNECT);
            }
        }

        // Camera and Audio permissions (for background recording)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(Manifest.permission.CAMERA);
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(Manifest.permission.RECORD_AUDIO);
        }

        // Storage permissions
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO)
                    != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.READ_MEDIA_VIDEO);
            }
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.READ_EXTERNAL_STORAGE);
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
            }
        }

        if (!permissionsToRequest.isEmpty()) {
            Log.d(TAG, "Requesting " + permissionsToRequest.size() + " permissions");
            ActivityCompat.requestPermissions(this,
                    permissionsToRequest.toArray(new String[0]),
                    REQUEST_PERMISSIONS);
        } else {
            Log.d(TAG, "All permissions already granted");
            initializeCameraInBackground();
            authenticateUser();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (requestCode == REQUEST_PERMISSIONS) {
            boolean allGranted = true;
            ArrayList<String> deniedPermissions = new ArrayList<>();

            for (int i = 0; i < permissions.length; i++) {
                if (grantResults[i] != PackageManager.PERMISSION_GRANTED) {
                    Log.e(TAG, "Permission denied: " + permissions[i]);
                    deniedPermissions.add(permissions[i]);
                    allGranted = false;
                } else {
                    Log.d(TAG, "Permission granted: " + permissions[i]);
                }
            }

            if (allGranted) {
                Log.d(TAG, "All permissions granted!");
                Utils.toast(this, "All permissions granted!");
                initializeCameraInBackground();
                authenticateUser();
            } else {
                Log.e(TAG, "Some permissions were denied: " + deniedPermissions);
                Utils.toast(this, "Please grant all permissions. Missing: " + deniedPermissions.size());

                // Show which permissions are missing
                StringBuilder message = new StringBuilder("Missing permissions:\n");
                for (String perm : deniedPermissions) {
                    String permName = perm.substring(perm.lastIndexOf('.') + 1);
                    message.append("- ").append(permName).append("\n");
                }
                Utils.toast(this, message.toString());

                Log.w(TAG, "Camera will not be initialized - missing permissions");
            }
        }
    }

    /**
     * Initialize camera in background without showing preview
     * Camera is ready for recording but not displayed in UI
     */
    private void initializeCameraInBackground() {
        ListenableFuture<ProcessCameraProvider> cameraProviderFuture = ProcessCameraProvider.getInstance(this);
        cameraProviderFuture.addListener(() -> {
            try {
                cameraProvider = cameraProviderFuture.get();

                // Create recorder
                Recorder recorder = new Recorder.Builder()
                        .setQualitySelector(QualitySelector.from(Quality.SD))
                        .build();
                videoCapture = VideoCapture.withOutput(recorder);

                // Bind camera without preview
                CameraSelector cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA;
                cameraProvider.unbindAll();
                cameraProvider.bindToLifecycle(this, cameraSelector, videoCapture);

                Log.d(TAG, "Camera initialized in background (no preview)");
                Utils.toast(this, "Camera ready for recording");

            } catch (ExecutionException | InterruptedException e) {
                Log.e(TAG, "Error initializing camera", e);
                Utils.toast(MainActivity.this, "Camera error: " + e.getMessage());
            }
        }, ContextCompat.getMainExecutor(this));
    }
}