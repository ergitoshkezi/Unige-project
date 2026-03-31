package com.example.rabiot;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.view.Gravity;
import android.widget.Toast;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

/**
 * Created by Kelvin on 5/8/16.
 * Updated to handle permissions and fix access issues
 */
public class Utils {

    // Request code for enabling Bluetooth
    public static final int REQUEST_ENABLE_BT = 1;

    /**
     * Check if Bluetooth is available and enabled on the device
     */
    public static boolean checkBluetooth(BluetoothAdapter bluetoothAdapter) {
        // Ensures Bluetooth is available on the device and it is enabled. If not,
        // displays a dialog requesting user permission to enable Bluetooth.
        if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled()) {
            return false;
        } else {
            return true;
        }
    }

    /**
     * Request user to enable Bluetooth
     */
    public static void requestUserBluetooth(Activity activity) {
        // Check for BLUETOOTH_ADMIN permission before requesting enable
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(activity, android.Manifest.permission.BLUETOOTH_ADMIN)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(activity,
                        new String[]{android.Manifest.permission.BLUETOOTH_ADMIN},
                        REQUEST_ENABLE_BT);
                return;
            }
        }

        try {
            Intent enableBtIntent = new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE);
            activity.startActivityForResult(enableBtIntent, REQUEST_ENABLE_BT);
        } catch (SecurityException e) {
            toast(activity, "Permission denied: Cannot enable Bluetooth");
        }
    }

    /**
     * Display a toast message at the center-bottom of the screen
     */
    public static void toast(Context context, String message) {
        Toast toast = Toast.makeText(context, message, Toast.LENGTH_SHORT);
        toast.setGravity(Gravity.CENTER | Gravity.BOTTOM, 0, 0);
        toast.show();
    }
}