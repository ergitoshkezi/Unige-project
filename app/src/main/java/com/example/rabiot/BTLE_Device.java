package com.example.rabiot;

import android.Manifest;
import android.bluetooth.BluetoothDevice;

import androidx.annotation.RequiresPermission;

/**
 * Created by Kelvin on 5/8/16.
 */
public class BTLE_Device {

    private final BluetoothDevice bluetoothDevice;
    private int rssi;

    public BTLE_Device(BluetoothDevice bluetoothDevice) {
        this.bluetoothDevice = bluetoothDevice;
    }

    /**
     * FIX: Added the missing getter for the BluetoothDevice object
     */
    public BluetoothDevice getBluetoothDevice() {
        return bluetoothDevice;
    }

    public String getAddress() {
        return bluetoothDevice.getAddress();
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    public String getName() {
        return bluetoothDevice.getName();
    }

    public void setRSSI(int rssi) {
        this.rssi = rssi;
    }

    public int getRSSI() {
        return rssi;
    }
}