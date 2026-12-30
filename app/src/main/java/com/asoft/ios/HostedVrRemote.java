package com.asoft.ios;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import java.util.UUID;

/**
 * The Samsung Gear VR and Google Daydream controllers: Bluetooth LE remotes that Android does not show as input devices, so
 * the app speaks to them itself (the packets: VrPacket). Android 12 and later; the two Bluetooth permissions are asked for
 * only when the user picks "Pair a VR controller". Nothing else of the app uses this class but HostedPad and the settings
 * row, so it can be left out. Not run with a real controller yet.
 */
@SuppressLint({"MissingPermission", "NewApi"})
final class HostedVrRemote {
    static final int REQ_BLUETOOTH = 33;
    private static final String TAG = "hosted";
    private static final long SCAN_MS = 20_000, KEEP_MS = 60_000;
    private static final UUID CONFIG = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final Handler UI = new Handler(Looper.getMainLooper());
    /** The scan under way, so that a second tap starts no second one. */
    private static ScanCallback scanning;

    interface Listener {
        void vrPacket(VrPacket p);

        void vrGone();
    }

    private final Listener listener;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic command;
    private boolean gear, closed;
    private final Runnable keep = new Runnable() {
        @Override
        public void run() {
            if (!closed && command != null) {
                send(VrPacket.GEAR_KEEP);
                UI.postDelayed(this, KEEP_MS);
            }
        }
    };

    static boolean supported(Context c) {
        return Build.VERSION.SDK_INT >= 31 && c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE);
    }

    private static boolean permitted(Context c) {
        return c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                && c.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED;
    }

    private static BluetoothAdapter adapter(Context c) {
        BluetoothManager m = c.getSystemService(BluetoothManager.class);
        return m == null ? null : m.getAdapter();
    }

    // -- pairing, from the settings

    /** The settings row was tapped. */
    static void pair(Activity a) {
        if (HostedPrefs.vrRemote(a) != null) {
            new Ask(a).setTitle(HostedPrefs.vrRemoteName(a))
                    .setMessage(R.string.vision_vr_paired_message)
                    .setPositiveButton(R.string.vision_vr_forget_button, (d, w) -> HostedPrefs.setVrRemote(a, null, null))
                    .setNegativeButton(R.string.vision_vr_keep_button, null).show();
            return;
        }
        new Ask(a).setTitle(R.string.vision_vr_pair_title)
                .setMessage(R.string.vision_vr_pair_message)
                .setPositiveButton(R.string.vision_vr_search_button, (d, w) -> {
                    if (permitted(a)) {
                        search(a);
                    } else {
                        a.requestPermissions(new String[] {Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT},
                                REQ_BLUETOOTH);
                    }
                })
                .setNegativeButton(R.string.common_cancel, null).show();
    }

    /** The answer to the permission question. */
    static void answered(Activity a) {
        if (permitted(a)) {
            search(a);
        } else {
            Toast.makeText(a, R.string.vision_vr_permission_denied_toast, Toast.LENGTH_LONG).show();
        }
    }

    /** Whether a device of this name is one of the two. */
    static boolean known(String name) {
        return name != null && (name.startsWith("Gear VR Controller") || name.startsWith("Daydream controller"));
    }

    private static void search(Activity a) {
        BluetoothAdapter bt = adapter(a);
        if (bt == null || !bt.isEnabled()) {
            Toast.makeText(a, R.string.vision_vr_bluetooth_off_toast, Toast.LENGTH_LONG).show();
            return;
        }
        // one that Android already knows does not advertise again
        for (BluetoothDevice d : bt.getBondedDevices()) {
            if (known(d.getName())) {
                found(a, d.getAddress(), d.getName());
                return;
            }
        }
        BluetoothLeScanner scanner = bt.getBluetoothLeScanner();
        if (scanner == null || scanning != null) {
            return;
        }
        Context app = a.getApplicationContext();
        Runnable none = () -> {
            stop(scanner);
            Toast.makeText(app, R.string.vision_vr_none_found_toast, Toast.LENGTH_LONG).show();
        };
        scanning = new ScanCallback() {
            @Override
            public void onScanResult(int type, ScanResult r) {
                String name = r.getScanRecord() == null ? null : r.getScanRecord().getDeviceName();
                if (known(name) && scanning == this) {
                    UI.removeCallbacks(none);
                    stop(scanner);
                    found(app, r.getDevice().getAddress(), name);
                }
            }
        };
        scanner.startScan(scanning);
        UI.postDelayed(none, SCAN_MS);
        Toast.makeText(app, R.string.vision_vr_searching_toast, Toast.LENGTH_SHORT).show();
    }

    private static void stop(BluetoothLeScanner scanner) {
        if (scanning != null) {
            try {
                scanner.stopScan(scanning);
            } catch (RuntimeException e) {
                Log.i(TAG, "vr: the search did not stop: " + e);
            }
            scanning = null;
        }
    }

    private static void found(Context c, String address, String name) {
        HostedPrefs.setVrRemote(c, address, name);
        Toast.makeText(c, c.getString(R.string.vision_vr_found_toast, name), Toast.LENGTH_LONG).show();
    }

    // -- the connection, while visionOS is on the screen

    /** The paired remote's connection (Android completes it when the controller wakes); null: none paired, or not permitted. */
    static HostedVrRemote open(Context c, Listener listener) {
        String address = HostedPrefs.vrRemote(c);
        if (address == null || !supported(c) || !permitted(c)) {
            return null;
        }
        BluetoothAdapter bt = adapter(c);
        if (bt == null) {
            return null;
        }
        HostedVrRemote r = new HostedVrRemote(listener);
        try {
            r.gatt = bt.getRemoteDevice(address).connectGatt(c.getApplicationContext(), true, r.callback, BluetoothDevice.TRANSPORT_LE);
        } catch (RuntimeException e) {
            Log.i(TAG, "vr: no connection: " + e);
            return null;
        }
        return r;
    }

    private HostedVrRemote(Listener listener) {
        this.listener = listener;
    }

    void close() {
        closed = true;
        UI.removeCallbacks(keep);
        if (gatt != null) {
            if (command != null) {
                send(VrPacket.GEAR_OFF);
            }
            gatt.close();
            gatt = null;
        }
    }

    @SuppressWarnings("deprecation")
    private void send(byte[] bytes) {
        command.setValue(bytes);
        command.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        gatt.writeCharacteristic(command);
    }

    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
            UI.post(() -> {
                if (closed) {
                    return;
                }
                Log.i(TAG, "vr: " + (state == BluetoothProfile.STATE_CONNECTED ? "connected" : "not connected (" + status + ")"));
                if (state == BluetoothProfile.STATE_CONNECTED) {
                    // the Gear VR's packet is 60 bytes: more than the 20 a link carries before it is asked for more
                    if (!g.requestMtu(185)) {
                        g.discoverServices();
                    }
                } else {
                    command = null;
                    UI.removeCallbacks(keep);
                    listener.vrGone();
                }
            });
        }

        @Override
        public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
            UI.post(() -> {
                if (!closed) {
                    g.discoverServices();
                }
            });
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            UI.post(() -> {
                if (closed) {
                    return;
                }
                BluetoothGattService s = g.getService(UUID.fromString(VrPacket.GEAR_SERVICE));
                gear = s != null;
                if (s == null) {
                    s = g.getService(UUID.fromString(VrPacket.DAYDREAM_SERVICE));
                }
                BluetoothGattCharacteristic n = s == null ? null
                        : s.getCharacteristic(UUID.fromString(gear ? VrPacket.GEAR_NOTIFY : VrPacket.DAYDREAM_NOTIFY));
                BluetoothGattDescriptor d = n == null ? null : n.getDescriptor(CONFIG);
                if (d == null) {
                    Log.i(TAG, "vr: not a controller this app knows");
                    return;
                }
                g.setCharacteristicNotification(n, true);
                d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                g.writeDescriptor(d);
            });
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            UI.post(() -> {
                if (closed || !gear) {
                    return;
                }
                BluetoothGattService s = g.getService(UUID.fromString(VrPacket.GEAR_SERVICE));
                command = s == null ? null : s.getCharacteristic(UUID.fromString(VrPacket.GEAR_WRITE));
                if (command != null) {
                    send(VrPacket.GEAR_SENSOR);
                    UI.removeCallbacks(keep);
                    UI.postDelayed(keep, KEEP_MS);
                }
            });
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            byte[] value = c.getValue() == null ? null : c.getValue().clone();
            UI.post(() -> {
                VrPacket p = closed ? null : gear ? VrPacket.gear(value) : VrPacket.daydream(value);
                if (p != null) {
                    listener.vrPacket(p);
                }
            });
        }
    };
}
