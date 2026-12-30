package local.yuanbao.helper;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import java.util.function.Consumer;
import moe.shizuku.api.BinderContainer;

/** Minimal pure-Java client matching upstream RikkaApps/Shizuku-API AIDL protocol (zero external SDK). */
public final class ShizukuBridge {
    static final String MANAGER_PKG = "moe.shizuku.privileged.api";
    static final String EXTRA_BINDER = "moe.shizuku.privileged.api.intent.extra.BINDER";
    private static final String SVC_DESC = "moe.shizuku.server.IShizukuService";
    private static final String APP_DESC = "moe.shizuku.server.IShizukuApplication";
    private static final String PROC_DESC = "moe.shizuku.server.IRemoteProcess";

    private static final int TX_NEW_PROCESS = IBinder.FIRST_CALL_TRANSACTION + 7;            // 8
    private static final int TX_REQUEST_PERMISSION = IBinder.FIRST_CALL_TRANSACTION + 14;    // 15
    private static final int TX_CHECK_SELF_PERMISSION = IBinder.FIRST_CALL_TRANSACTION + 15; // 16
    private static final int TX_ATTACH_APP_V13 = IBinder.FIRST_CALL_TRANSACTION + 17;        // 18
    private static final int TX_ATTACH_APP_V11 = 14;

    private static final int APP_TX_BIND_APP = IBinder.FIRST_CALL_TRANSACTION + 1;           // 2
    private static final int APP_TX_DISPATCH_PERM = IBinder.FIRST_CALL_TRANSACTION + 2;      // 3

    private static final int PROC_TX_WAIT_FOR = IBinder.FIRST_CALL_TRANSACTION + 3;          // 4
    private static final int PROC_TX_DESTROY = IBinder.FIRST_CALL_TRANSACTION + 5;           // 6

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile IBinder binder;
    private static volatile boolean binderReady;
    private static volatile boolean permissionGranted;
    private static volatile Consumer<Boolean> pendingPermCallback;
    private static volatile int pendingPermCode;

    private static final Binder APP_STUB = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == APP_TX_BIND_APP) {
                data.enforceInterface(APP_DESC);
                if (data.readInt() != 0) {
                    Bundle b = Bundle.CREATOR.createFromParcel(data);
                    permissionGranted = b.getBoolean("shizuku:attach-reply-permission-granted", false);
                }
                binderReady = true;
                return true;
            }
            if (code == APP_TX_DISPATCH_PERM) {
                data.enforceInterface(APP_DESC);
                int reqCode = data.readInt();
                boolean allowed = false;
                if (data.readInt() != 0) {
                    Bundle b = Bundle.CREATOR.createFromParcel(data);
                    allowed = b.getBoolean("shizuku:request-permission-reply-allowed", false);
                }
                permissionGranted = allowed;
                final Consumer<Boolean> cb = pendingPermCallback;
                if (cb != null && reqCode == pendingPermCode) {
                    pendingPermCallback = null;
                    final boolean granted = allowed;
                    MAIN.post(() -> cb.accept(granted));
                }
                return true;
            }
            return super.onTransact(code, data, reply, flags);
        }
    };

    private static final IBinder.DeathRecipient DEATH = () -> {
        binder = null;
        binderReady = false;
        permissionGranted = false;
    };

    static synchronized void onBinderReceived(IBinder incoming, Context ctx) {
        if (incoming == null || !incoming.pingBinder()) return;
        if (binder == incoming && binder.pingBinder()) return;
        IBinder old = binder;
        if (old != null) {
            try { old.unlinkToDeath(DEATH, 0); } catch (Throwable ignored) {}
        }
        binder = incoming;
        binderReady = false;
        permissionGranted = false;
        try { incoming.linkToDeath(DEATH, 0); } catch (Throwable ignored) {}
        String pkg = ctx != null ? ctx.getPackageName() : "local.yuanbao.helper";
        try {
            if (!attachV13(incoming, pkg)) {
                attachV11(incoming, pkg);
                binderReady = true;
            }
        } catch (Throwable ignored) {
            try {
                attachV11(incoming, pkg);
                binderReady = true;
            } catch (Throwable ignored2) {}
        }
    }

    private static boolean attachV13(IBinder b, String pkg) throws RemoteException {
        Bundle args = new Bundle();
        args.putInt("shizuku:attach-api-version", 13);
        args.putString("shizuku:attach-package-name", pkg);
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SVC_DESC);
            data.writeStrongBinder(APP_STUB);
            data.writeInt(1);
            args.writeToParcel(data, 0);
            boolean ok = b.transact(TX_ATTACH_APP_V13, data, reply, 0);
            if (ok) reply.readException();
            return ok;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static void attachV11(IBinder b, String pkg) throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SVC_DESC);
            data.writeStrongBinder(APP_STUB);
            data.writeString(pkg);
            b.transact(TX_ATTACH_APP_V11, data, reply, 0);
            reply.readException();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    static boolean isInstalled(Context c) {
        try {
            c.getPackageManager().getPackageInfo(MANAGER_PKG, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean isAlive() {
        IBinder b = binder;
        return b != null && b.pingBinder();
    }

    static boolean isReady() {
        return isAlive() && binderReady;
    }

    static boolean hasPermission() {
        if (permissionGranted) return true;
        IBinder b = binder;
        if (b == null || !b.pingBinder()) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SVC_DESC);
            if (!b.transact(TX_CHECK_SELF_PERMISSION, data, reply, 0)) return false;
            reply.readException();
            boolean granted = reply.readInt() != 0;
            if (granted) permissionGranted = true;
            return granted;
        } catch (Throwable ignored) {
            return false;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    static boolean requestPermission(int requestCode, Consumer<Boolean> callback) {
        IBinder b = binder;
        if (b == null || !b.pingBinder()) return false;
        pendingPermCode = requestCode;
        pendingPermCallback = callback;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SVC_DESC);
            data.writeInt(requestCode);
            boolean ok = b.transact(TX_REQUEST_PERMISSION, data, reply, 0);
            if (ok) reply.readException();
            return ok;
        } catch (Throwable ignored) {
            pendingPermCallback = null;
            return false;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    static int runCommand(String[] cmd) throws Exception {
        IBinder b = binder;
        if (b == null || !b.pingBinder()) {
            throw new IllegalStateException("未连接到 Shizuku 服务");
        }
        IBinder proc = null;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SVC_DESC);
            data.writeStringArray(cmd);
            data.writeStringArray(null);
            data.writeString(null);
            if (!b.transact(TX_NEW_PROCESS, data, reply, 0)) {
                throw new IllegalStateException("Shizuku 不支持执行命令");
            }
            reply.readException();
            proc = reply.readStrongBinder();
        } finally {
            reply.recycle();
            data.recycle();
        }
        if (proc == null) throw new IllegalStateException("Shizuku 未返回进程句柄");
        try {
            Parcel wd = Parcel.obtain();
            Parcel wr = Parcel.obtain();
            try {
                wd.writeInterfaceToken(PROC_DESC);
                proc.transact(PROC_TX_WAIT_FOR, wd, wr, 0);
                wr.readException();
                return wr.readInt();
            } finally {
                wr.recycle();
                wd.recycle();
            }
        } finally {
            Parcel dd = Parcel.obtain();
            Parcel dr = Parcel.obtain();
            try {
                dd.writeInterfaceToken(PROC_DESC);
                proc.transact(PROC_TX_DESTROY, dd, dr, 0);
                dr.readException();
            } catch (Throwable ignored) {
            } finally {
                dr.recycle();
                dd.recycle();
            }
        }
    }

    /** Receives the Shizuku server binder when the app starts (called by Shizuku server under adb/root). */
    public static final class Provider extends ContentProvider {
        @Override public boolean onCreate() { return true; }
        @Override public Bundle call(String method, String arg, Bundle extras) {
            if ("sendBinder".equals(method) && extras != null) {
                extras.setClassLoader(BinderContainer.class.getClassLoader());
                BinderContainer container = extras.getParcelable(EXTRA_BINDER);
                if (container != null && container.binder != null) {
                    onBinderReceived(container.binder, getContext());
                }
                return new Bundle();
            }
            if ("getBinder".equals(method)) {
                IBinder b = binder;
                if (b == null || !b.pingBinder()) return null;
                Bundle out = new Bundle();
                out.putParcelable(EXTRA_BINDER, new BinderContainer(b));
                return out;
            }
            return new Bundle();
        }
        @Override public Cursor query(Uri uri, String[] p, String s, String[] sa, String so) { return null; }
        @Override public String getType(Uri uri) { return null; }
        @Override public Uri insert(Uri uri, ContentValues v) { return null; }
        @Override public int delete(Uri uri, String s, String[] sa) { return 0; }
        @Override public int update(Uri uri, ContentValues v, String s, String[] sa) { return 0; }
    }
}
