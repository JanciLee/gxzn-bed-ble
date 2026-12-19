package local.bedframe.probe;

import android.app.Activity;
import android.app.Instrumentation;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import java.util.Locale;
import java.util.UUID;

/** Foreground diagnostic run. No subscriptions, characteristic writes or scan logs. */
@SuppressWarnings("deprecation")
public final class Probe extends Instrumentation {
    private final Handler main = new Handler(Looper.getMainLooper());
    private BluetoothLeScanner scanner;
    private BluetoothGatt gatt;
    private boolean done;
    private String address;
    private final Runnable timeout = () -> end("timeout");

    private static UUID uuid(String id) {
        return UUID.fromString("0000" + id + "-0000-1000-8000-00805f9b34fb");
    }

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        address = args == null ? "" : args.getString("address", "").toUpperCase(Locale.ROOT);
        if (!BluetoothAdapter.checkBluetoothAddress(address)) { end("specify -e address MAC"); return; }
        try {
            scanner = getTargetContext().getSystemService(BluetoothManager.class).getAdapter().getBluetoothLeScanner();
            if (scanner == null) { end("scanner unavailable"); return; }
            main.postDelayed(timeout, 10000);
            scanner.startScan(null, new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scan);
        } catch (RuntimeException failure) { end("scan unavailable"); }
    }

    private void stopScan() {
        BluetoothLeScanner active = scanner;
        scanner = null;
        if (active != null) active.stopScan(scan);
    }

    private final ScanCallback scan = new ScanCallback() {
        @Override public void onScanFailed(int code) {
            if (scanner != null) end("scan failed " + code);
        }
        @Override public void onScanResult(int type, ScanResult result) {
            if (scanner == null || !address.equals(result.getDevice().getAddress())) return;
            try { stopScan(); } catch (RuntimeException error) { end("stop scan failed"); return; }
            main.removeCallbacks(timeout);
            main.postDelayed(timeout, 12000);
            main.postDelayed(() -> {
                if (done) return;
                try {
                    gatt = result.getDevice().connectGatt(getTargetContext(), false, callback, BluetoothDevice.TRANSPORT_LE);
                    if (gatt == null) end("connection rejected");
                } catch (RuntimeException error) { end("connect failed"); }
            }, 300);
        }
    };

    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt client, int status, int state) {
            main.post(() -> {
                if (done || gatt != client) return;
                try {
                    if (status != BluetoothGatt.GATT_SUCCESS || state != BluetoothProfile.STATE_CONNECTED
                            || !client.discoverServices()) end("connection or discovery failed");
                } catch (RuntimeException error) { end("discovery failed"); }
            });
        }

        @Override public void onServicesDiscovered(BluetoothGatt client, int status) {
            main.post(() -> {
                if (done || gatt != client) return;
                if (status != BluetoothGatt.GATT_SUCCESS) { end("discovery failed"); return; }
                BluetoothGattService service = client.getService(uuid("fff1"));
                if (service == null) { end("missing FFF1"); return; }
                BluetoothGattCharacteristic rx = service.getCharacteristic(uuid("fff2"));
                BluetoothGattCharacteristic tx = service.getCharacteristic(uuid("fff3"));
                if (rx == null || (rx.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) == 0
                        || rx.getDescriptor(uuid("2902")) == null) { end("missing FFF2 notify or CCCD"); return; }
                if (tx == null || (tx.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE) == 0) {
                    end("missing FFF3 write"); return;
                }
                end("compatible");
            });
        }
    };

    private void end(String reason) {
        if (done) return;
        done = true;
        main.removeCallbacksAndMessages(null);
        try { stopScan(); } catch (RuntimeException ignored) {}
        if (gatt != null) {
            try { gatt.disconnect(); } catch (RuntimeException ignored) {}
            try { gatt.close(); } catch (RuntimeException ignored) {}
        }
        Bundle result = new Bundle();
        result.putString("result", reason);
        finish("compatible".equals(reason) ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
    }
}
