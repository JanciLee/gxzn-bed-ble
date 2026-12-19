package local.bedframe.remote;

import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.ParcelUuid;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.*;
import local.bedframe.remote.Protocol.Command;

/** All session state, UI actions and timers are serialized on the main looper. */
@SuppressWarnings("deprecation")
final class BedBleClient {
    private static final UUID SERVICE = uuid("fff1"), RX = uuid("fff2"), TX = uuid("fff3"), CCCD = uuid("2902");

    enum State { OFF, SCANNING, PICKING, CONNECTING, READY }
    interface Listener {
        void connection(State state, int rssi);
        void devices(List<Candidates.Entry> rows, boolean finished);
        void status(Protocol.Status status);
        void position(Protocol.Position position);
        void log(String text);
        void notice(String message);
        void holdEnded();
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context context;
    private final Listener ui;
    private State state = State.OFF;
    private int rssi;
    private BluetoothLeScanner scanner;
    private ScanCallback scan;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic rx, tx;
    private BluetoothGattDescriptor subscribing;
    private boolean baselinePending;
    private final SharedPreferences saved;
    private final Candidates candidates = new Candidates();
    private final Map<String, BluetoothDevice> devices = new HashMap<>();
    private Candidates.Entry selected;
    private void showDevices(boolean finished) { ui.devices(candidates.visible(), finished); }
    private final Runnable refresh = () -> showDevices(false);
    private final Runnable scanTimeout = () -> {
        if (state != State.PICKING) { fail("未找到已保存的床架，请靠近或换设备"); return; }
        if (!stopScan()) { fail("无法停止扫描"); return; }
        showDevices(true);
    };
    private final Runnable setupTimeout = () -> fail("连接超时");

    BedBleClient(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        saved = this.context.getSharedPreferences("bed", Context.MODE_PRIVATE);
        ui = listener;
    }

    private static UUID uuid(String shortId) {
        return UUID.fromString("0000" + shortId + "-0000-1000-8000-00805f9b34fb");
    }

    private void transition(State next) {
        state = next;
        ui.connection(next, rssi);
    }

    String savedName() { return saved.getString("name", ""); }

    void connect(boolean choose) {
        if (state != State.OFF) return;
        try {
            BluetoothManager manager = context.getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            scanner = adapter == null ? null : adapter.getBluetoothLeScanner();
            if (scanner == null) { fail("请先打开蓝牙"); return; }
            String target = choose ? null : saved.getString("address", null);
            transition(target == null ? State.PICKING : State.SCANNING);
            if (target == null) ui.devices(Collections.emptyList(), false);
            long deadline = SystemClock.elapsedRealtime() + 10000;
            scan = new ScanCallback() {
                @Override public void onScanFailed(int errorCode) {
                    if (scan == this) fail("扫描失败 " + errorCode);
                }

                @Override public void onScanResult(int type, ScanResult result) {
                    if (scan != this) return;
                    if (SystemClock.elapsedRealtime() >= deadline) { scanTimeout.run(); return; }
                    BluetoothDevice device = result.getDevice();
                    ScanRecord record = result.getScanRecord();
                    String address = device.getAddress();
                    if (target != null && !target.equals(address)) return;
                    String name = record == null ? null : record.getDeviceName();
                    if (target != null && (name == null || name.isEmpty())) name = savedName();
                    boolean advertised = record != null && record.getServiceUuids() != null
                            && record.getServiceUuids().contains(new ParcelUuid(SERVICE));
                    devices.put(address, device);
                    Candidates.Entry entry = candidates.update(address, name, result.getRssi(), advertised);
                    if (target != null) select(entry);
                    else if (!main.hasCallbacks(refresh)) main.postDelayed(refresh, 400);
                }
            };
            main.postDelayed(scanTimeout, 10000);
            scanner.startScan(null, new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scan);
        } catch (RuntimeException error) { fail("请检查蓝牙和定位权限"); }
    }

    void select(Candidates.Entry entry) {
        if (state != State.PICKING && state != State.SCANNING) return;
        BluetoothDevice device = devices.get(entry.address);
        if (device == null) return;
        if (!stopScan()) { fail("无法停止扫描"); return; }
        selected = entry;
        rssi = entry.rssi;
        candidates.clear();
        devices.clear();
        transition(State.CONNECTING);
        main.postDelayed(() -> open(device), 300);
    }

    private boolean stopScan() {
        main.removeCallbacks(refresh);
        main.removeCallbacks(scanTimeout);
        ScanCallback active = scan;
        scan = null;
        try {
            if (active != null) scanner.stopScan(active);
            return true;
        } catch (RuntimeException error) { return false; }
        finally { scanner = null; }
    }

    private void open(BluetoothDevice device) {
        if (state != State.CONNECTING) return;
        try {
            main.postDelayed(setupTimeout, 12000);
            gatt = device.connectGatt(context, false, callbacks, BluetoothDevice.TRANSPORT_LE);
            if (gatt == null) fail("无法连接床架");
        } catch (RuntimeException error) { fail("无法建立蓝牙连接"); }
    }

    private void discover(int status, int link) {
        if (status != BluetoothGatt.GATT_SUCCESS || link != BluetoothProfile.STATE_CONNECTED) {
            fail("蓝牙已断开 " + status);
        } else if (state != State.CONNECTING || rx != null || !gatt.discoverServices()) {
            fail("无法发现服务");
        }
    }

    private void services(int status) {
        BluetoothGattService service = gatt.getService(SERVICE);
        if (state != State.CONNECTING || status != BluetoothGatt.GATT_SUCCESS || rx != null) {
            fail("无法发现服务");
            return;
        }
        rx = service == null ? null : service.getCharacteristic(RX);
        tx = service == null ? null : service.getCharacteristic(TX);
        if (rx == null || tx == null || rx.getDescriptor(CCCD) == null
                || (rx.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) == 0
                || (tx.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE) == 0) {
            fail("该设备不是兼容的 FFF1 床架");
            return;
        }
        subscribe(rx);
    }

    private void subscribe(BluetoothGattCharacteristic characteristic) {
        subscribing = characteristic.getDescriptor(CCCD);
        if (subscribing == null && characteristic == tx) {
            notificationsReady();
            return;
        }
        if (subscribing == null || !gatt.setCharacteristicNotification(characteristic, true)
                || !subscribing.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                || !gatt.writeDescriptor(subscribing)) fail("无法开启通知");
    }

    private void subscribed(BluetoothGattDescriptor descriptor, int status) {
        if (subscribing == null || subscribing != descriptor || status != BluetoothGatt.GATT_SUCCESS) {
            fail("通知配置异常");
            return;
        }
        subscribing = null;
        if (descriptor.getCharacteristic() == rx) subscribe(tx);
        else notificationsReady();
    }

    private void notificationsReady() {
        main.removeCallbacks(setupTimeout);
        main.postDelayed(() -> {
            baselinePending = true;
            gate.begin(Command.QUERY);
        }, 1500);
    }

    private final WriteGate gate = new WriteGate(new WriteGate.Port() {
        public long now() { return SystemClock.elapsedRealtime(); }
        public void schedule(Runnable task, long delay) { main.postDelayed(task, delay); }
        public void cancel(Runnable task) { main.removeCallbacks(task); }
        public void fault(String reason) { fail(reason); }
        public void limitReached() {
            ui.holdEnded();
            ui.notice("已满 15 秒，停止连发");
        }
        public boolean write(Command cmd) {
            try {
                tx.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
                if (!tx.setValue(cmd.encode()) || !gatt.writeCharacteristic(tx)) return false;
                ui.log("TX  BLE," + cmd.code);
                return true;
            } catch (RuntimeException error) { return false; }
        }
    });

    boolean send(Command cmd) {
        if (state != State.READY) return false;
        if (gate.begin(cmd)) return true;
        if (state == State.READY) ui.notice("上一条指令尚未完成，本次未发送");
        return false;
    }

    void release() { gate.release(); }

    private void written(BluetoothGattCharacteristic ch, int status) {
        if (!gate.complete(ch == tx && status == BluetoothGatt.GATT_SUCCESS)) return;
        if (baselinePending) {
            baselinePending = false;
            saved.edit().putString("address", selected.address).putString("name", selected.label()).apply();
            transition(State.READY);
        }
    }

    private void receive(BluetoothGattCharacteristic ch, byte[] data) {
        if (ch != rx && ch != tx) return;
        Protocol.Status status = Protocol.decodeA1(data);
        Protocol.Position position = Protocol.decodeA8(data);
        if (status != null) {
            ui.status(status);
            ui.log("RX  A1  语音" + (status.voice ? "开" : "关") + "  音量 " + status.volume);
        } else if (position != null) {
            ui.position(position);
            ui.log("RX  A8  头 " + position.headRaw + "  腿 " + position.legRaw);
        } else ui.log("RX  未识别  " + data.length + " B");
    }

    // Binder callbacks can arrive after close. Only dispatch for the current GATT instance.
    private void dispatch(BluetoothGatt source, Runnable action) {
        main.post(() -> {
            if (source != gatt) return;
            try { action.run(); }
            catch (RuntimeException error) { fail("蓝牙操作异常"); }
        });
    }

    private final BluetoothGattCallback callbacks = new BluetoothGattCallback() {
        // Deliberately leave MTU alone. MTU events never advance the handshake.
        @Override public void onConnectionStateChange(BluetoothGatt g, int status, int link) {
            dispatch(g, () -> discover(status, link));
        }
        @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
            dispatch(g, () -> services(status));
        }
        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            dispatch(g, () -> subscribed(d, status));
        }
        @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic ch, int status) {
            dispatch(g, () -> written(ch, status));
        }
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch) {
            byte[] value = ch.getValue();
            if (value == null) return;
            byte[] snapshot = value.clone();
            dispatch(g, () -> receive(ch, snapshot));
        }
    };

    private void fail(String message) {
        disconnect();
        ui.notice(message);
    }

    void disconnect() {
        main.removeCallbacksAndMessages(null);
        gate.reset();
        baselinePending = false;
        stopScan();
        BluetoothGatt old = gatt;
        gatt = null;
        rx = tx = null;
        subscribing = null;
        candidates.clear();
        devices.clear();
        selected = null;
        rssi = 0;
        ui.holdEnded();
        transition(State.OFF);
        if (old != null) {
            try { old.disconnect(); } catch (RuntimeException ignored) {}
            try { old.close(); } catch (RuntimeException ignored) {}
        }
    }
}
